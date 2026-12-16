# HTTP ETag Before / After Benchmark Suite

Lean k6 + Telegraf benchmark evaluating the Phase 2 HTTP ETag implementation (`feat/etag`, ADR-0009) against the pre-ETag baseline (`b1f6d51`).

## Scenario

Single scenario ([`etag-revalidation.js`](scripts/etag-revalidation.js)) running against **30 diagrams** seeded evenly at **500 KB / 1.0 MB / 1.5 MB**:

- **90% Conditional `GET /api/v1/diagrams/{id}`**: caches `ETag` per VU and sends `If-None-Match` (`304 Not Modified` on cache hit, `200 OK` on miss after another VU updates).
- **10% `PUT /api/v1/diagrams/{id}`**: sends `If-Match: "v{n}"` on After (`200` / `412`) vs. JSON body `version` on Before (`200` / `409`), creating real cache invalidations.

Load profiles:
- `--quick` (~25s): `5s → 5`, `15s @ 10`, `5s → 0` VUs (smoke test).
- `--full` (~4m30s): `30s → 10`, `30s → 50`, `1m @ 50`, `30s → 100`, `1m @ 100`, `30s → 0` VUs.


## Usage

Prerequisites: Docker (or Podman socket) + Docker Compose, Bash, Python 3.

### Quick smoke test (~25s)
```bash
./benchmarks/etag/scripts/run-etag-benchmark-suite.sh --after --quick
python3 benchmarks/etag/scripts/compare-results.py --quick
```

### Full Before vs. After comparison (10 → 50 → 100 VUs)
```bash
# 1. Baseline (dev @ b1f6d51)
./benchmarks/etag/scripts/run-etag-benchmark-suite.sh --before --full

# 2. After (feat/etag)
./benchmarks/etag/scripts/run-etag-benchmark-suite.sh --after --full

# 3. Print Markdown comparison table
python3 benchmarks/etag/scripts/compare-results.py
```

Results and analysis: [docs/phase2/etag-benchmark-report.md](../../docs/phase2/etag-benchmark-report.md).
Raw benchmark results & parse scripts (GitHub Gist): [DiagramIO Phase 2 HTTP ETag Benchmark Raw Results & Scripts](https://gist.github.com/MihnixArch0n/7ad43481781f561c50b9f83df0faf44c).
