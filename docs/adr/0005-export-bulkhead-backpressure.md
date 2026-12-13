# ADR-0005: Export Bulkhead and Bounded Queue

**Date**: 2026-12-13
**Status**: proposed
**Deciders**: Phase 2 Member 2 (pending team review)

## Context

Unrestricted export concurrency can exhaust CPU and memory resources.
Export workloads must not consume unlimited execution capacity.

## Decision

Use a dedicated ThreadPoolExecutor with four workers and an ArrayBlockingQueue of twenty waiting jobs.
Reject overload with HTTP 429 instead of allowing unbounded queue growth.
Expose worker, queue and rejection metrics.

## Alternatives Considered

- Unbounded queue: accepts more work but risks memory exhaustion.
- Shared executor: simpler configuration but reduces workload isolation.

## Consequences

- Bounds export execution concurrency and waiting capacity.
- Provides explicit backpressure during overload.
- Clients must handle HTTP 429 and retry appropriately.
- Worker isolation does not eliminate shared CPU or database contention.
