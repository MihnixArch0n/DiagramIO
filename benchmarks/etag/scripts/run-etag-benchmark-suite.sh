#!/usr/bin/env bash
set -euo pipefail

MODE=""
QUICK_MODE="false"

while [[ $# -gt 0 ]]; do
  case $1 in
    --before)
      MODE="before"
      shift
      ;;
    --after)
      MODE="after"
      shift
      ;;
    --quick)
      QUICK_MODE="true"
      shift
      ;;
    --full)
      QUICK_MODE="false"
      shift
      ;;
    *)
      echo "Unknown option: $1"
      echo "Usage: $0 --before | --after [--quick | --full]"
      exit 1
      ;;
  esac
done

if [ -z "$MODE" ]; then
  echo "Usage: $0 --before | --after [--quick | --full]"
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BENCHMARK_DIR="$(dirname "$SCRIPT_DIR")"
ROOT_DIR="$(dirname "$(dirname "$BENCHMARK_DIR")")"
cd "$ROOT_DIR"

SCRIPTS_DIR="$BENCHMARK_DIR/scripts"
RESULTS_DIR="${RESULTS_DIR:-$BENCHMARK_DIR/results}"
MONITORING_DIR="$BENCHMARK_DIR/monitoring"
BASELINE_COMMIT="b1f6d51"
TMP_BENCH="/tmp/diagramio-etag-bench-backup"
CURRENT_BRANCH="$(git rev-parse --abbrev-ref HEAD)"
SWITCHED_BRANCH="false"

mkdir -p "$RESULTS_DIR" "$MONITORING_DIR/metrics"
chmod 777 "$RESULTS_DIR" "$MONITORING_DIR/metrics" 2>/dev/null || true

# Auto-detect accessible Docker/Podman socket for standard or rootless setups.
if [ -z "${DOCKER_SOCK:-}" ]; then
  if [ -n "${XDG_RUNTIME_DIR:-}" ] && [ -S "$XDG_RUNTIME_DIR/podman/podman.sock" ]; then
    export DOCKER_SOCK="$XDG_RUNTIME_DIR/podman/podman.sock"
  elif [ -n "${XDG_RUNTIME_DIR:-}" ] && [ -S "$XDG_RUNTIME_DIR/docker.sock" ]; then
    export DOCKER_SOCK="$XDG_RUNTIME_DIR/docker.sock"
  elif [ -S "/var/run/docker.sock" ]; then
    export DOCKER_SOCK="/var/run/docker.sock"
  fi
fi

cleanup() {
  docker compose -f "$MONITORING_DIR/docker-compose.telegraf.yml" down 2>/dev/null || true
  if [ "$SWITCHED_BRANCH" = "true" ] && [ -n "$CURRENT_BRANCH" ] && [ "$CURRENT_BRANCH" != "HEAD" ]; then
    echo "Restoring branch $CURRENT_BRANCH..."
    rm -rf "$TMP_BENCH"
    cp -r "$BENCHMARK_DIR" "$TMP_BENCH"
    git checkout -f "$CURRENT_BRANCH"
    rm -rf "$BENCHMARK_DIR"
    cp -r "$TMP_BENCH" "$BENCHMARK_DIR"
    rm -rf "$TMP_BENCH"
    chmod -R a+rX "$BENCHMARK_DIR" 2>/dev/null || true
    chmod -R 777 "$RESULTS_DIR" "$MONITORING_DIR/metrics" 2>/dev/null || true
  fi
}
trap cleanup EXIT

PREFIX="$MODE"
if [ "$QUICK_MODE" = "true" ]; then
  PREFIX="${MODE}-quick"
fi

echo "=========================================================="
echo " [1/7] Preparing $MODE environment (quick=$QUICK_MODE)..."
echo "=========================================================="
rm -f "$RESULTS_DIR/${PREFIX}"* "$MONITORING_DIR/metrics/"* 2>/dev/null || true

if [ "$MODE" = "before" ]; then
  if ! git diff --quiet || ! git diff --cached --quiet; then
    echo "ERROR: Uncommitted changes detected in tracked files. Commit or stash before running --before." >&2
    exit 1
  fi
  rm -rf "$TMP_BENCH"
  cp -r "$BENCHMARK_DIR" "$TMP_BENCH"
  git checkout "$BASELINE_COMMIT"
  SWITCHED_BRANCH="true"
  rm -rf "$BENCHMARK_DIR"
  cp -r "$TMP_BENCH" "$BENCHMARK_DIR"
  chmod -R a+rX "$BENCHMARK_DIR" 2>/dev/null || true
  chmod -R 777 "$RESULTS_DIR" "$MONITORING_DIR/metrics" 2>/dev/null || true
fi

echo "[2/7] Cleaning up existing containers and volumes..."
docker compose down -v 2>/dev/null || true
docker compose -f "$MONITORING_DIR/docker-compose.telegraf.yml" down 2>/dev/null || true
docker rm -f diagramio_k6 2>/dev/null || true

echo "[3/7] Building and starting application stack..."
docker compose up -d --build

echo "Waiting for http://localhost:8080/api/v1/health to become ready..."
HEALTHY="false"
for _ in $(seq 1 60); do
  STATUS=$(curl -s -o /dev/null -w "%{http_code}" http://localhost:8080/api/v1/health 2>/dev/null || true)
  if [ "$STATUS" = "200" ]; then
    echo "Application is UP and HEALTHY!"
    HEALTHY="true"
    break
  fi
  sleep 2
  echo -n "."
done
echo ""

if [ "$HEALTHY" != "true" ]; then
  echo "ERROR: Application did not become healthy within 120s." >&2
  docker compose logs --tail=50 app || true
  exit 1
fi

echo "[4/7] Seeding 30 diagrams (500 KB / 1.0 MB / 1.5 MB) before starting Telegraf..."
docker run --rm -i --network=host -v "$SCRIPTS_DIR:/scripts:ro" grafana/k6 run \
  -e TARGET_URL="http://localhost:8080" \
  -e TARGET_COUNT="30" \
  /scripts/seed-data.js

echo "[5/7] Starting minimal Telegraf monitoring (diagramio_app Docker metrics)..."
docker compose -f "$MONITORING_DIR/docker-compose.telegraf.yml" up -d
sleep 2

echo "[6/7] Running k6 ETag benchmark (mode=$MODE, quick=$QUICK_MODE)..."
docker rm -f diagramio_k6 2>/dev/null || true
K6_EXIT=0
docker run --rm -i --network=host --name diagramio_k6 \
  -v "$SCRIPTS_DIR:/scripts:ro" -v "$RESULTS_DIR:/results" \
  grafana/k6 run \
  -e TARGET_URL="http://localhost:8080" \
  -e MODE="$MODE" \
  -e QUICK="$QUICK_MODE" \
  --summary-export="/results/${PREFIX}-summary.json" \
  /scripts/etag-revalidation.js || K6_EXIT=$?

echo "[7/7] Stopping Telegraf and saving telemetry..."
docker compose -f "$MONITORING_DIR/docker-compose.telegraf.yml" down 2>/dev/null || true

if [ -f "$MONITORING_DIR/metrics/loadtest-metrics.out" ]; then
  cp "$MONITORING_DIR/metrics/loadtest-metrics.out" "$RESULTS_DIR/${PREFIX}-telegraf.out"
  echo "Saved raw metrics to $RESULTS_DIR/${PREFIX}-telegraf.out"
fi

echo "=========================================================="
echo " ETag Benchmark completed for: ${PREFIX} (k6 exit=${K6_EXIT})"
echo "=========================================================="

COMPARE_ARGS=()
if [ "$QUICK_MODE" = "true" ]; then
  COMPARE_ARGS+=("--quick")
fi
python3 "$SCRIPTS_DIR/compare-results.py" "${COMPARE_ARGS[@]}" || true

exit "$K6_EXIT"
