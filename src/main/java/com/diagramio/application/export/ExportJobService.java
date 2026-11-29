
package com.diagramio.application.export;

import com.diagramio.domain.access.Caller;
import com.diagramio.domain.diagram.Diagram;
import com.diagramio.domain.diagram.DiagramQueryService;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import jakarta.annotation.PreDestroy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.json.JsonMapper;

/**
 * Single-instance MVP. Jobs/results are intentionally lost on application restart.
 * A bounded executor isolates export work from HTTP request threads.
 */
@Service
public class ExportJobService {

    // Phase 2 WBS: four dedicated workers.
    private static final int WORKERS = 4;
    private static final int QUEUE_CAPACITY = 20;
    private static final int MAX_RETAINED_JOBS = 40;
    private static final int MAX_EXPORT_BYTES = 3 * 1024 * 1024;
    private static final Duration RESULT_TTL = Duration.ofMinutes(10);

    private final DiagramQueryService diagramService;
    private final ExportOwnershipReader ownershipReader;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private final ConcurrentHashMap<UUID, Job> jobs =
            new ConcurrentHashMap<>();

    private final Object admissionLock = new Object();

    private final ThreadPoolExecutor executor;

    // Resilience4j Circuit Breaker
    private final CircuitBreaker exportReadCircuitBreaker;

    private final int queueCapacity;
    private final int maxRetainedJobs;

    private final AtomicLong rejectedJobs = new AtomicLong();

    private final Counter succeededCounter;
    private final Counter failedCounter;
    private final Timer durationTimer;

    // =========================================================
    // CONSTRUCTORS
    // =========================================================

    // Preserve existing unit tests.
    public ExportJobService(DiagramQueryService diagramService) {
        this(
                diagramService,
                legacyOwnershipReader(diagramService),
                WORKERS,
                QUEUE_CAPACITY,
                MAX_RETAINED_JOBS,
                new SimpleMeterRegistry()
        );
    }

    public ExportJobService(
            DiagramQueryService diagramService,
            MeterRegistry meterRegistry) {

        this(
                diagramService,
                legacyOwnershipReader(diagramService),
                WORKERS,
                QUEUE_CAPACITY,
                MAX_RETAINED_JOBS,
                meterRegistry
        );
    }

    // Compatibility constructor.
    public ExportJobService(
            DiagramQueryService diagramService,
            ExportOwnershipReader ownershipReader,
            MeterRegistry meterRegistry) {

        this(
                diagramService,
                ownershipReader,
                WORKERS,
                QUEUE_CAPACITY,
                MAX_RETAINED_JOBS,
                meterRegistry
        );
    }

    // Production constructor: Spring injects configured Circuit Breaker.
    @Autowired
    public ExportJobService(
            DiagramQueryService diagramService,
            ExportOwnershipReader ownershipReader,
            MeterRegistry meterRegistry,
            CircuitBreaker exportReadCircuitBreaker) {

        this(
                diagramService,
                ownershipReader,
                WORKERS,
                QUEUE_CAPACITY,
                MAX_RETAINED_JOBS,
                meterRegistry,
                exportReadCircuitBreaker
        );
    }

    // Legacy constructor used by Bulkhead tests.
    ExportJobService(
            DiagramQueryService diagramService,
            int workers,
            int queueCapacity,
            int maxRetainedJobs) {

        this(
                diagramService,
                legacyOwnershipReader(diagramService),
                workers,
                queueCapacity,
                maxRetainedJobs,
                new SimpleMeterRegistry()
        );
    }

    ExportJobService(
            DiagramQueryService diagramService,
            int workers,
            int queueCapacity,
            int maxRetainedJobs,
            MeterRegistry meterRegistry) {

        this(
                diagramService,
                legacyOwnershipReader(diagramService),
                workers,
                queueCapacity,
                maxRetainedJobs,
                meterRegistry
        );
    }

    // Compatibility constructor with default Circuit Breaker.
    ExportJobService(
            DiagramQueryService diagramService,
            ExportOwnershipReader ownershipReader,
            int workers,
            int queueCapacity,
            int maxRetainedJobs,
            MeterRegistry meterRegistry) {

        this(
                diagramService,
                ownershipReader,
                workers,
                queueCapacity,
                maxRetainedJobs,
                meterRegistry,
                CircuitBreaker.ofDefaults("diagramioExportRead")
        );
    }

    // Main constructor.
    ExportJobService(
            DiagramQueryService diagramService,
            ExportOwnershipReader ownershipReader,
            int workers,
            int queueCapacity,
            int maxRetainedJobs,
            MeterRegistry meterRegistry,
            CircuitBreaker exportReadCircuitBreaker) {

        if (workers < 1 || queueCapacity < 1
                || maxRetainedJobs < workers + queueCapacity) {
            throw new IllegalArgumentException(
                    "Invalid export bulkhead limits"
            );
        }

        this.diagramService =
                java.util.Objects.requireNonNull(diagramService);

        this.ownershipReader =
                java.util.Objects.requireNonNull(ownershipReader);

        this.exportReadCircuitBreaker =
                java.util.Objects.requireNonNull(exportReadCircuitBreaker);

        this.queueCapacity = queueCapacity;
        this.maxRetainedJobs = maxRetainedJobs;

        // =====================================================
        // BULKHEAD: ThreadPoolExecutor
        // =====================================================

        AtomicInteger nextThread = new AtomicInteger();

        this.executor = new ThreadPoolExecutor(
                workers,
                workers,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                task -> {
                    Thread worker = new Thread(
                            task,
                            "diagramio-export-" + nextThread.incrementAndGet()
                    );

                    worker.setDaemon(true);
                    return worker;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );

        // =====================================================
        // MICROMETER MONITORING
        // =====================================================

        java.util.Objects.requireNonNull(
                meterRegistry,
                "meterRegistry must not be null"
        );

        this.succeededCounter =
                Counter.builder("diagramio.export.jobs.succeeded")
                        .description("Completed JSON exports that succeeded")
                        .register(meterRegistry);

        this.failedCounter =
                Counter.builder("diagramio.export.jobs.failed")
                        .description("Completed JSON exports that failed")
                        .register(meterRegistry);

        this.durationTimer =
                Timer.builder("diagramio.export.duration")
                        .description("Background JSON export processing duration")
                        .publishPercentileHistogram()
                        .register(meterRegistry);

        Gauge.builder(
                "diagramio.export.workers.limit",
                executor,
                ThreadPoolExecutor::getMaximumPoolSize
        ).register(meterRegistry);

        Gauge.builder(
                "diagramio.export.workers.active",
                executor,
                ThreadPoolExecutor::getActiveCount
        ).register(meterRegistry);

        Gauge.builder(
                "diagramio.export.queue.depth",
                executor,
                e -> e.getQueue().size()
        ).register(meterRegistry);

        Gauge.builder(
                "diagramio.export.queue.capacity",
                this,
                e -> e.queueCapacity
        ).register(meterRegistry);

        Gauge.builder(
                "diagramio.export.jobs.retained",
                jobs,
                m -> m.size()
        ).register(meterRegistry);

        FunctionCounter.builder(
                        "diagramio.export.jobs.rejected",
                        rejectedJobs,
                        AtomicLong::get
                )
                .description("Export submissions rejected by admission limits")
                .register(meterRegistry);
    }

    // =========================================================
    // LEGACY OWNERSHIP READER
    // =========================================================

    /**
     * Compatibility fallback for existing unit tests.
     */
    private static ExportOwnershipReader legacyOwnershipReader(
            DiagramQueryService diagramService) {

        return (diagramId, ownerId) -> {
            Diagram diagram = diagramService.getDiagramById(
                    diagramId,
                    Caller.user(ownerId)
            );

            return Optional.of(diagram.isOwner(ownerId));
        };
    }

    // =========================================================
    // SUBMIT EXPORT
    // =========================================================

    public ExportJobView submit(UUID diagramId, UUID ownerId) {

        requireAuthenticated(ownerId);

        requireOwnership(diagramId, ownerId);

        Job job = new Job(
                UUID.randomUUID(),
                diagramId,
                ownerId
        );

        synchronized (admissionLock) {

            cleanupExpired();

            if (jobs.size() >= maxRetainedJobs) {
                rejectedJobs.incrementAndGet();
                throw overloaded();
            }

            jobs.put(job.id, job);

            try {
                executor.execute(() -> execute(job));

            } catch (RejectedExecutionException e) {

                jobs.remove(job.id, job);

                rejectedJobs.incrementAndGet();

                throw overloaded();
            }
        }

        return job.view();
    }

    // =========================================================
    // BULKHEAD STATISTICS
    // =========================================================

    public ExportBulkheadStats bulkheadStats() {

        return new ExportBulkheadStats(
                executor.getMaximumPoolSize(),
                executor.getActiveCount(),
                executor.getQueue().size(),
                queueCapacity,
                rejectedJobs.get(),
                executor.getCompletedTaskCount(),
                jobs.size()
        );
    }

    // =========================================================
    // JOB STATUS
    // =========================================================

    public ExportJobView status(UUID jobId, UUID requesterId) {

        return requireJob(jobId, requesterId).view();
    }

    // =========================================================
    // DOWNLOAD EXPORT
    // =========================================================

    public byte[] download(UUID jobId, UUID requesterId) {

        Job job = requireJob(jobId, requesterId);

        // Revalidate ownership before download.
        requireOwnership(job.diagramId, requesterId);

        if (job.status != ExportJobStatus.SUCCEEDED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Export is not ready"
            );
        }

        return job.output.clone();
    }

    // =========================================================
    // FIND JOB
    // =========================================================

    private Job requireJob(UUID jobId, UUID requesterId) {

        requireAuthenticated(requesterId);

        cleanupExpired();

        Job job = jobs.get(jobId);

        if (job == null || !job.ownerId.equals(requesterId)) {

            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Export job not found"
            );
        }

        return job;
    }

    // =========================================================
    // CIRCUIT BREAKER: OWNERSHIP CHECK
    // =========================================================

    private void requireOwnership(UUID diagramId, UUID ownerId) {

        if (diagramId == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "diagramId is required"
            );
        }

        Optional<Boolean> ownership;

        try {

            ownership = exportReadCircuitBreaker.executeSupplier(
                    () -> ownershipReader.isOwner(diagramId, ownerId)
            );

        } catch (CallNotPermittedException e) {

            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Export service temporarily unavailable"
            );
        }

        if (ownership.isEmpty()) {

            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Diagram not found"
            );
        }

        if (!ownership.get()) {

            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only diagram owner can export"
            );
        }
    }

    // =========================================================
    // ASYNC EXPORT WORKER + CIRCUIT BREAKER
    // =========================================================

    private void execute(Job job) {

        long started = System.nanoTime();

        job.status = ExportJobStatus.RUNNING;

        boolean succeeded = false;

        try {

            // Circuit Breaker protects database read.
            Diagram diagram = exportReadCircuitBreaker.executeSupplier(
                    () -> diagramService.getDiagramById(
                            job.diagramId,
                            Caller.user(job.ownerId)
                    )
            );

            if (!diagram.isOwner(job.ownerId)) {
                throw new IllegalStateException(
                        "Export permission revoked"
                );
            }

            // One database read, then serialize the immutable JSON.
            var root = jsonMapper.createObjectNode();

            root.put("diagramId", diagram.getId().toString());
            root.put("title", diagram.getTitle());
            root.put("diagramType", diagram.getDiagramType().name());
            root.put("version", diagram.getVersion());
            root.put("exportedAt", Instant.now().toString());

            root.set(
                    "data",
                    jsonMapper.readTree(diagram.getData().json())
            );

            byte[] output = jsonMapper.writeValueAsString(root)
                    .getBytes(StandardCharsets.UTF_8);

            if (output.length > MAX_EXPORT_BYTES) {
                throw new IllegalStateException(
                        "Export exceeds output limit"
                );
            }

            job.output = output;

            succeeded = true;

        } catch (CallNotPermittedException e) {

            // Circuit Breaker is OPEN.
            job.errorCode = "EXPORT_UNAVAILABLE";

        } catch (Exception e) {

            // Never expose exception details or source JSON.
            job.errorCode = "EXPORT_FAILED";

        } finally {

            job.completedAt = Instant.now();

            durationTimer.record(
                    System.nanoTime() - started,
                    TimeUnit.NANOSECONDS
            );

            if (succeeded) {

                succeededCounter.increment();

                job.status = ExportJobStatus.SUCCEEDED;

            } else {

                failedCounter.increment();

                job.status = ExportJobStatus.FAILED;
            }
        }
    }

    // =========================================================
    // CLEANUP EXPIRED JOBS
    // =========================================================

    private void cleanupExpired() {

        Instant cutoff = Instant.now().minus(RESULT_TTL);

        jobs.entrySet().removeIf(entry -> {

            Job job = entry.getValue();

            Instant completedAt = job.completedAt;

            return completedAt != null
                    && completedAt.isBefore(cutoff);
        });
    }

    // =========================================================
    // AUTHENTICATION
    // =========================================================

    private static void requireAuthenticated(UUID userId) {

        if (userId == null) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required"
            );
        }
    }

    // =========================================================
    // OVERLOAD HANDLING
    // =========================================================

    private static ResponseStatusException overloaded() {

        return new ResponseStatusException(
                HttpStatus.TOO_MANY_REQUESTS,
                "Export service busy"
        );
    }

    // =========================================================
    // SHUTDOWN
    // =========================================================

    @PreDestroy
    public void shutdown() {

        executor.shutdownNow();
    }

    // =========================================================
    // JOB MODEL
    // =========================================================

    private static final class Job {

        private final UUID id;
        private final UUID diagramId;
        private final UUID ownerId;

        private final Instant createdAt = Instant.now();

        private volatile ExportJobStatus status =
                ExportJobStatus.QUEUED;

        private volatile Instant completedAt;

        private volatile String errorCode;

        private volatile byte[] output;

        private Job(UUID id, UUID diagramId, UUID ownerId) {

            this.id = id;
            this.diagramId = diagramId;
            this.ownerId = ownerId;
        }

        private ExportJobView view() {

            return new ExportJobView(
                    id,
                    diagramId,
                    status,
                    createdAt,
                    completedAt,
                    errorCode
            );
        }
    }
}
