# Phase 2 - Concurrency and Resilience Benchmark Report

## 1. Scope

Member 2: High Concurrency, Async and Resilience.

Implemented:
- Version-aware Caffeine Cache-Aside.
- Per-key cache stampede protection.
- Cache invalidation after committed writes.
- Combined share authorization and revision lookup.
- Asynchronous JSON export.
- Four-worker bulkhead and twenty-slot bounded queue.
- Circuit Breaker using Resilience4j.
- Gzip compression and HikariCP tuning.
- Actuator health checks and Prometheus metrics.

## 2. Environment

- Windows 11 and Docker Desktop.
- 16 logical CPU cores.
- Java 25 and Gradle 9.9.1.
- PostgreSQL 18.
- Locust 2.47.0.
- Approximately 123.6 KiB per diagram payload.
- Twenty diagram fixtures.
- Baseline commit: a212ed6.
- Optimized commit: de83ba9.

## 3. Controlled Before/After Benchmark

Same read workload, identity encoding, user counts,
payload size and benchmark duration.

| Users | Before RPS | After RPS | Before P95 | After P95 | Before P99 | After P99 |
|---|---:|---:|---:|---:|---:|---:|
| 10 | 91.17 | 91.66 | 8 ms | 8 ms | 11 ms | 9 ms |
| 50 | 462.86 | 465.08 | 11 ms | 10 ms | 14 ms | 13 ms |
| 100 | 909.45 | 924.96 | 15 ms | 14 ms | 25 ms | 20 ms |

All six runs reported zero request failures.

At 100 users:
- Throughput increased by approximately 1.71%.
- P95 decreased by approximately 6.67%.
- P99 decreased by 20%.

This comparison includes integrated Phase 2 changes
before the final share-read JOIN optimization.
It does not isolate the contribution of Member 2.

## 4. Distributed Cache Saturation

Four Locust workers, 100 users, 90 seconds,
identity encoding and zero task wait time.

| Metric | Before JOIN | After JOIN |
|---|---:|---:|
| Requests | 90095 | 92170 |
| Throughput | 1102.18 RPS | 1126.08 RPS |
| Average latency | 90 ms | 88 ms |
| P95 | 120 ms | 120 ms |
| P99 | 150 ms | 150 ms |
| Error rate | 0% | 0% |

Throughput increased by approximately 2.17%.
The difference may be within run-to-run variation.
The optimized cache-hit path combines two database
lookups into one projection query.

## 5. Mixed Workload

Fifty readers and twenty one-shot exporters per run.
Each run lasted 90 seconds with gzip encoding.

| Metric | Run 1 | Run 2 |
|---|---:|---:|
| Total requests | 39787 | 39454 |
| Read RPS | 443.05 | 439.69 |
| Read P95 | 19 ms | 19 ms |
| Read P99 | 29 ms | 37 ms |
| Successful exports | 20 | 20 |
| Failed requests | 0 | 0 |

Cumulative monitoring:
- Successful exports: 40.
- Failed exports: 0.
- Rejected exports: 0.
- Cache hit ratio: approximately 99.95%.
- Worker limit: 4.
- Queue capacity: 20.
- Database connection timeouts: 0.

The workload validates a burst of export submissions,
not sustained export saturation.

## 6. Test Results

Full local test execution, including E2E:

- Test suites: 51.
- Tests: 540.
- Passed: 540.
- Failures: 0.
- Errors: 0.
- Skipped: 0.
- Success rate: 100%.
- Build duration: 1 minute 10 seconds.

Command:
./gradlew clean test

Full local test validation passed.
Remote CI validation remains pending.

## 7. KPI Evaluation

| Target | Observed | Status |
|---|---:|---|
| Cache throughput >= 1500 RPS | 1126.08 RPS | Not met |
| Cache P95 < 3 ms | 120 ms under saturation | Not met |
| Mixed read P95 < 10 ms | 19 ms | Not met |
| Mixed workload successful exports | 40/40 | Passed |
| Request error rate | 0% | Passed in measured runs |

## 8. Limitations

- Local hardware differs from the required Kaggle environment.
- Some single-process Locust runs encountered CPU saturation.
- Internal metrics were unavailable for the final distributed
  saturation run because the monitoring token was missing.
- Resource usage evidence requires separate aggregation.
- Historical database records with missing payload blobs
  require separate storage recovery.
- In-memory export jobs do not survive application restarts.
- Remote CI and team review remain pending.

## 9. Reproduction

- benchmarks/concurrency/seed.py
- benchmarks/concurrency/run_comparison.sh
- benchmarks/concurrency/run_mixed.py
- tests/locust/locustfile.py
- benchmarks/concurrency/comparison_summary.csv

## 10. Conclusion

The concurrency and resilience mechanisms are implemented
and validated by local functional tests and load tests.
Measured requests completed without errors.
The remaining performance targets and environment-specific
validation must be addressed before full Phase 2 acceptance.
