#!/usr/bin/env bash
set -euo pipefail

ROOT="$(pwd)"
RESULTS="$ROOT/benchmarks/concurrency/results/comparison"

mkdir -p "$RESULTS"

export DIAGRAMIO_ACCEPT_ENCODING=identity

run_suite() {
    local label="$1"
    local port="$2"
    local fixtures="$3"

    export DIAGRAMIO_FIXTURES="$fixtures"

    echo "===== WARMUP: $label ====="

    python -m locust \
        -f tests/locust/locustfile.py \
        CacheReadUser \
        --headless \
        --host "http://127.0.0.1:$port" \
        --users 10 \
        --spawn-rate 10 \
        --run-time 20s \
        --only-summary

    for users in 10 50 100; do
        echo "===== $label - $users USERS ====="

        python -m locust \
            -f tests/locust/locustfile.py \
            CacheReadUser \
            --headless \
            --host "http://127.0.0.1:$port" \
            --users "$users" \
            --spawn-rate 10 \
            --run-time 90s \
            --reset-stats \
            --only-summary \
            --csv "$RESULTS/${label}_${users}" \
            --html "$RESULTS/${label}_${users}.html"

        sleep 10
    done
}

echo "===== STOP AFTER ====="
docker stop diagramio_app diagramio_db

echo "===== BEFORE BENCHMARK ====="
run_suite before 8082 \
    "$ROOT/../DiagramIO-baseline/benchmarks/concurrency/fixtures.json"

echo "===== STOP BEFORE ====="
docker stop diagramio_baseline_app diagramio_baseline_db

echo "===== START AFTER ====="
docker start diagramio_db

sleep 10

docker start diagramio_app

sleep 30

curl --fail --max-time 10 \
    http://127.0.0.1:8081/api/v1/health

echo "===== AFTER BENCHMARK ====="
run_suite after 8081 \
    "$ROOT/benchmarks/concurrency/fixtures.json"

echo "===== ALL BENCHMARKS COMPLETED ====="
