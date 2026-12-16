# Empirical Benchmark Report: HTTP ETag & Conditional Requests

> **Hardware:** 4 vCPU, 15 GiB RAM (GitHub Codespaces `standardLinux32gb`)  
> **Load Generator:** Grafana **k6** (10 $\to$ 50 $\to$ 100 VUs over 4m00s, 30 diagrams seeded evenly at 500 KB / 1.0 MB / 1.5 MB)  
> **Telemetry:** **Telegraf** (`[[inputs.docker]]` for `diagramio_app` container CPU, RAM, and Disk I/O)  
> **Baseline (`--before`):** `b1f6d51` (`dev` — no ETag / `If-None-Match` / `If-Match`)  
> **Target (`--after`):** `b15fcaf` (`feat/etag`, [ADR-0009](../adr/0009-http-etag-conditional-requests.md))  
> **Benchmark Artifacts (GitHub Gist):** [DiagramIO Phase 2 HTTP ETag Benchmark Raw Results & Scripts](https://gist.github.com/MihnixArch0n/7ad43481781f561c50b9f83df0faf44c)

---

## 1. Benchmark Scenario

[`etag-revalidation.js`](../../benchmarks/etag/scripts/etag-revalidation.js) simulates realistic collaborative read/write traffic against **30 diagrams** (10 $\times$ 500 KB, 10 $\times$ 1.0 MB, 10 $\times$ 1.5 MB):

- **90% Conditional `GET /api/v1/diagrams/{id}`:** Each VU caches the last seen `ETag` per diagram and sends `If-None-Match`. On `feat/etag`, unchanged diagrams return `304 Not Modified` via metadata-only lookup (`DiagramQueryService.getDiagramMetadataById`), skipping Claim-Check blob I/O and 0.5–1.5 MB JSON serialization; invalidated diagrams return `200 OK` with the new `ETag`.
- **10% `PUT /api/v1/diagrams/{id}`:** Uses `If-Match: "v{n}"` on After (`200` / `412`) vs. JSON body `version` on Before (`200` / `409`), creating continuous cache invalidations (~21–31 writes/sec across 30 diagrams).

Load profile (`--full`): `30s → 10`, `30s → 50`, `1m @ 50`, `30s → 100`, `1m @ 100`, `30s → 0` VUs.

---

## 2. Benchmark Results (Before vs After)

| Metric | Before (`b1f6d51`) | After (`feat/etag`) | Delta |
|---|---:|---:|---:|
| **Throughput (RPS)** | 209.81 req/s | **311.50 req/s** | **+48.5%** |
| **Total Requests** | 50,387 | **74,802** | **+24,415 (+48.5%)** |
| **Average Latency** | 190.10 ms | **122.99 ms** | **-35.3%** |
| **Median Latency ($p50$)** | 159.30 ms | **98.65 ms** | **-38.1%** |
| **90th Percentile ($p90$)** | 384.27 ms | **254.43 ms** | **-33.8%** |
| **95th Percentile ($p95$)** | 463.09 ms | **318.53 ms** | **-31.2%** |
| **99th Percentile ($p99$)** | 653.43 ms | **468.04 ms** | **-28.4%** |
| **Data Received (Total)** | 42,958.82 MB (178.88 MB/s) | **45,414.28 MB (189.12 MB/s)** | +5.7% (for +48.5% reqs) |
| **Avg Bytes / Request** | ~0.85 MB/req | **~0.61 MB/req** | **-28.8%** |
| **Error Rate (`http_req_failed`)** | 0.202% (102 / 50,387) | **0.063% (47 / 74,802)** | **-68.8% error rate** |

---

## 3. Container Telemetry (Telegraf)

| Metric | Before (`b1f6d51`) | After (`feat/etag`) | Delta / Notes |
|---|---:|---:|---|
| **App CPU % (avg / p95)** | 178.8% / 214.0% | **180.2% / 216.5%** | +0.8% (same CPU budget serves +48.5% RPS) |
| **App Container RAM (avg / max)** | 810.0 / 1240.1 MB | **1056.9 / 1235.7 MB** | Peak RAM unchanged (~1.24 GB) |
| **App Disk Read I/O** | 0.00 MB (page-cached) | **0.08 MB** | Page-cached on both runs |

---

## 4. Raw Artifacts

* **Benchmark Artifacts Gist:** [https://gist.github.com/MihnixArch0n/7ad43481781f561c50b9f83df0faf44c](https://gist.github.com/MihnixArch0n/7ad43481781f561c50b9f83df0faf44c)
  * [`before-summary.json`](../../benchmarks/etag/results/before-summary.json) & [`after-summary.json`](../../benchmarks/etag/results/after-summary.json): k6 load test summaries and percentiles (`10 → 50 → 100` VUs).
  * [`before-telegraf.out`](../../benchmarks/etag/results/before-telegraf.out) & [`after-telegraf.out`](../../benchmarks/etag/results/after-telegraf.out): Raw Telegraf container CPU, RAM, and Disk I/O telemetry streams.
  * [`compare-results.py`](../../benchmarks/etag/scripts/compare-results.py): Before/after k6 + Telegraf comparison parser.
* Reproducible runner script: [`run-etag-benchmark-suite.sh`](../../benchmarks/etag/scripts/run-etag-benchmark-suite.sh)

---

## 5. Conclusions

- **+48.5% Higher Throughput at Identical CPU:** Even under heavy write contention (10% `PUT`s continuously invalidating a 30-diagram working set), `If-None-Match` $\to$ `304 Not Modified` eliminates Claim-Check blob reads and JSON serialization on cache hits, lifting throughput from `209.81 req/s` to `311.50 req/s` while keeping container CPU flat (`178.8%` vs `180.2%` avg).
- **31–38% Lower Latency Across All Percentiles:** Median latency drops from `159.30 ms` to `98.65 ms` (-38.1%), $p95$ from `463.09 ms` to `318.53 ms` (-31.2%), and $p99$ from `653.43 ms` to `468.04 ms` (-28.4%).
- **28.8% Less Network Payload per Request:** Total transferred data stayed nearly flat (+5.7%) despite serving 24,415 (+48.5%) additional requests.
