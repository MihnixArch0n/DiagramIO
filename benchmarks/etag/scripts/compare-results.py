#!/usr/bin/env python3
import argparse
import json
from pathlib import Path


def parse_k6_summary(path: Path) -> dict | None:
    if not path.exists():
        return None
    with path.open() as f:
        data = json.load(f)
    m = data.get("metrics", {})
    reqs = m.get("http_reqs", {})
    dur = m.get("http_req_duration", {})
    recv = m.get("data_received", {})
    failed = m.get("http_req_failed", {})

    return {
        "rps": reqs.get("rate", 0.0),
        "req_count": int(reqs.get("count", 0)),
        "lat_avg": dur.get("avg", 0.0),
        "lat_p95": dur.get("p(95)", 0.0),
        "lat_p99": dur.get("p(99)", 0.0),
        "recv_mb": recv.get("count", 0.0) / (1024 * 1024),
        "recv_mb_s": recv.get("rate", 0.0) / (1024 * 1024),
        "err_pct": failed.get("value", 0.0) * 100.0,
    }


def parse_telegraf(path: Path) -> dict | None:
    if not path.exists():
        return None

    cpu_pct: list[float] = []
    mem_mb: list[float] = []
    blk_read: list[float] = []

    with path.open() as f:
        for line in f:
            line = line.strip()
            if not line.startswith("{"):
                continue
            try:
                rec = json.loads(line)
            except json.JSONDecodeError:
                continue

            name = rec.get("name")
            tags = rec.get("tags", {})
            fields = rec.get("fields", {})
            if "diagramio_app" not in tags.get("container_name", ""):
                continue

            if name == "docker_container_cpu" and "usage_percent" in fields:
                cpu_pct.append(float(fields["usage_percent"]))
            elif name == "docker_container_mem" and "usage" in fields:
                mem_mb.append(float(fields["usage"]) / (1024 * 1024))
            elif name == "docker_container_blkio" and "io_service_bytes_recursive_read" in fields:
                blk_read.append(float(fields["io_service_bytes_recursive_read"]))

    def avg(vals: list[float]) -> float:
        return sum(vals) / len(vals) if vals else 0.0

    def p95(vals: list[float]) -> float:
        if not vals:
            return 0.0
        s = sorted(vals)
        return s[min(len(s) - 1, int(len(s) * 0.95))]

    disk_read_mb = (max(blk_read) - min(blk_read)) / (1024 * 1024) if len(blk_read) >= 2 else 0.0

    return {
        "cpu_avg": avg(cpu_pct),
        "cpu_p95": p95(cpu_pct),
        "mem_avg": avg(mem_mb),
        "mem_max": max(mem_mb) if mem_mb else 0.0,
        "disk_read_mb": disk_read_mb,
        "has_blkio": len(blk_read) >= 2,
    }


def load_side(results_dir: Path, prefix: str) -> dict | None:
    k6 = parse_k6_summary(results_dir / f"{prefix}-summary.json")
    if k6 is None:
        return None
    tg = parse_telegraf(results_dir / f"{prefix}-telegraf.out") or {
        "cpu_avg": 0.0,
        "cpu_p95": 0.0,
        "mem_avg": 0.0,
        "mem_max": 0.0,
        "disk_read_mb": 0.0,
        "has_blkio": False,
    }
    return {**k6, **tg}


def fmt_delta(before: float, after: float) -> str:
    if before == 0:
        return "N/A"
    return f"{((after - before) / before) * 100.0:+.1f}%"


def fmt_disk(side: dict) -> str:
    val = side["disk_read_mb"]
    if not side["has_blkio"] or val == 0.0:
        return "0.00 MB (page-cached)"
    return f"{val:.2f} MB"


def main() -> None:
    parser = argparse.ArgumentParser(description="Compare Before vs. After ETag benchmark results.")
    parser.add_argument("--quick", action="store_true", help="Compare *-quick result files.")
    args = parser.parse_args()

    results_dir = Path(__file__).resolve().parent.parent / "results"
    suffix = "-quick" if args.quick else ""
    before = load_side(results_dir, f"before{suffix}")
    after = load_side(results_dir, f"after{suffix}")

    if before is None and after is None:
        print(f"No result files found in {results_dir} for suffix '{suffix or 'full'}'.")
        return

    if before is not None and after is not None:
        rows = [
            ("Throughput (RPS)", f"{before['rps']:.2f} req/s ({before['req_count']})", f"{after['rps']:.2f} req/s ({after['req_count']})", fmt_delta(before["rps"], after["rps"])),
            ("Latency Avg", f"{before['lat_avg']:.2f} ms", f"{after['lat_avg']:.2f} ms", fmt_delta(before["lat_avg"], after["lat_avg"])),
            ("Latency p95", f"{before['lat_p95']:.2f} ms", f"{after['lat_p95']:.2f} ms", fmt_delta(before["lat_p95"], after["lat_p95"])),
            ("Latency p99", f"{before['lat_p99']:.2f} ms", f"{after['lat_p99']:.2f} ms", fmt_delta(before["lat_p99"], after["lat_p99"])),
            ("Data Received", f"{before['recv_mb']:.2f} MB ({before['recv_mb_s']:.2f} MB/s)", f"{after['recv_mb']:.2f} MB ({after['recv_mb_s']:.2f} MB/s)", fmt_delta(before["recv_mb_s"], after["recv_mb_s"])),
            ("Error Rate", f"{before['err_pct']:.3f}%", f"{after['err_pct']:.3f}%", "-"),
            ("App CPU % (avg / p95)", f"{before['cpu_avg']:.1f}% / {before['cpu_p95']:.1f}%", f"{after['cpu_avg']:.1f}% / {after['cpu_p95']:.1f}%", fmt_delta(before["cpu_avg"], after["cpu_avg"])),
            ("App Container RAM (avg / max)", f"{before['mem_avg']:.1f} / {before['mem_max']:.1f} MB", f"{after['mem_avg']:.1f} / {after['mem_max']:.1f} MB", fmt_delta(before["mem_avg"], after["mem_avg"])),
            ("App Disk Read I/O", fmt_disk(before), fmt_disk(after), fmt_delta(before["disk_read_mb"], after["disk_read_mb"])),
        ]
        print("| Metric | Before (`b1f6d51`) | After (ETag) | Delta |")
        print("|---|---:|---:|---:|")
        for name, b_str, a_str, d_str in rows:
            print(f"| {name} | {b_str} | {a_str} | {d_str} |")
    else:
        label = "Before (`b1f6d51`)" if before is not None else "After (ETag)"
        side = before if before is not None else after
        assert side is not None
        rows = [
            ("Throughput (RPS)", f"{side['rps']:.2f} req/s ({side['req_count']})"),
            ("Latency Avg", f"{side['lat_avg']:.2f} ms"),
            ("Latency p95", f"{side['lat_p95']:.2f} ms"),
            ("Latency p99", f"{side['lat_p99']:.2f} ms"),
            ("Data Received", f"{side['recv_mb']:.2f} MB ({side['recv_mb_s']:.2f} MB/s)"),
            ("Error Rate", f"{side['err_pct']:.3f}%"),
            ("App CPU % (avg / p95)", f"{side['cpu_avg']:.1f}% / {side['cpu_p95']:.1f}%"),
            ("App Container RAM (avg / max)", f"{side['mem_avg']:.1f} / {side['mem_max']:.1f} MB"),
            ("App Disk Read I/O", fmt_disk(side)),
        ]
        print(f"| Metric | {label} |")
        print("|---|---:|")
        for name, val in rows:
            print(f"| {name} | {val} |")


if __name__ == "__main__":
    main()
