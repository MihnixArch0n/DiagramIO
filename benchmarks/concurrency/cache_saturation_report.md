# Cache Saturation Benchmark

Date: 2026-12-13
Branch: feature/phase2-concurrency
Backend commit: 22e9935

## Environment
- Java 25, Spring Boot 4.1.2
- PostgreSQL 18, Docker
- Locust 2.47.0, FastHttpUser
- 20 benchmark diagrams, target payload 128 KiB
- Zero think time

## Results

| Users | Requests | RPS | P95 (ms) | P99 (ms) | Error rate |
|---:|---:|---:|---:|---:|---:|
| 1 | 1484 | 101.20 | 15 | 17 | 0% |
| 10 | 51724 | 577.15 | 20 | 27 | 0% |
| 50 | 60477 | 706.41 | 83 | 100 | 0% |
| 100 | 57923 | 724.11 | 170 | 210 | 0% |

## Completed
- 297 local tests passed with skipE2e.
- Rebuilt Docker image from current source.
- Configured persistent Blob Storage volume.
- Identified missing legacy Blob payloads.
- Restored benchmark read flow using valid fixtures.
- Completed smoke and saturation benchmarks.
- 171608 successful requests, zero failures.

## Limitations
- Locust CPU exceeded 90% during 10/50/100-user tests.
- Backend maximum throughput is not yet established.
- Target 1500 RPS and P95 below 3ms not yet achieved.
- Legacy missing Blob payloads remain unresolved.
- Saturation results are not directly comparable with
  previous benchmarks using different workloads.

## Next Steps
- Distributed Locust benchmark.
- Monitor backend CPU, RAM and database connections.
- Fair Before/After comparison.
- Mixed workload and resilience testing.
- Complete ADRs and CI verification.
