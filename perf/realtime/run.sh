#!/usr/bin/env bash
# Harness đo SSE chuẩn hóa (QC-5 a): một stack, một seed, một harness từ SHA cuối; nguồn sản phẩm lấy từ <sha>.
# Cách dùng: perf/realtime/run.sh <sha> <hops|hops-proxy|latency|load-it-doi|load-don-ghi>
set -euo pipefail

if [ "$#" -lt 2 ]; then
  echo "Cách dùng: $0 <sha> <hops|hops-proxy|latency|load-it-doi|load-don-ghi>" >&2
  exit 2
fi

SHA_ARG="$1"
CASE_ARG="$2"
shift 2

case "$CASE_ARG" in
  hops|hops-proxy|latency|load-it-doi|load-don-ghi) ;;
  *)
    echo "[run] ca đo không hợp lệ: $CASE_ARG" >&2
    exit 2
    ;;
esac

HARNESS_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PRODUCT_SHA="$(git -C "$HARNESS_ROOT" rev-parse --verify "${SHA_ARG}^{commit}")"
SHA_SHORT="${PRODUCT_SHA:0:8}"

# Kiểm định scenarios.json trước khi dựng stack (AC-2, AC-3).
node "$HARNESS_ROOT/perf/realtime/validate-scenarios.mjs" "$HARNESS_ROOT/perf/realtime/scenarios.json"

STAGE_DIR="$(mktemp -d "${TMPDIR:-/tmp}/thi360-perf-stage.XXXXXX")"
cleanup() {
  rm -rf "$STAGE_DIR"
}
trap cleanup EXIT

echo "[run] xuất nguồn sản phẩm $SHA_SHORT vào $STAGE_DIR"
git -C "$HARNESS_ROOT" archive "$PRODUCT_SHA" | tar -x -C "$STAGE_DIR"

# Chép đè perf/stack (trừ .env.perf và .netprobe), perf/seed, perf/realtime, e2e/realtime-perf từ SHA cuối.
rm -rf "$STAGE_DIR/perf/stack" "$STAGE_DIR/perf/seed" "$STAGE_DIR/perf/realtime" "$STAGE_DIR/e2e/realtime-perf"
mkdir -p "$STAGE_DIR/perf/stack" "$STAGE_DIR/perf/seed" "$STAGE_DIR/perf/realtime" "$STAGE_DIR/e2e/realtime-perf"
tar -C "$HARNESS_ROOT/perf/stack" --exclude='.env.perf' --exclude='.env.perf.tmp' --exclude='.netprobe' -cf - . | tar -C "$STAGE_DIR/perf/stack" -xf -
tar -C "$HARNESS_ROOT/perf/seed" -cf - . | tar -C "$STAGE_DIR/perf/seed" -xf -
tar -C "$HARNESS_ROOT/perf/realtime" --exclude='out/*' -cf - . | tar -C "$STAGE_DIR/perf/realtime" -xf -
tar -C "$HARNESS_ROOT/e2e/realtime-perf" -cf - . | tar -C "$STAGE_DIR/e2e/realtime-perf" -xf -

# Khởi tạo/bổ sung .env.perf trước down -v (không in giá trị khóa).
"$HARNESS_ROOT/perf/stack/up.sh" --init-only

echo "[run] làm sạch stack thi360-perf (down -v) và dựng lại từ nguồn $SHA_SHORT"
(
  cd "$HARNESS_ROOT/perf/stack"
  docker compose -p thi360-perf --env-file .env.perf -f docker-compose.perf.yml down -v
  if [ "${PERF_SKIP_BUILD:-0}" = "1" ]; then
    ./up.sh
  else
    PERF_BUILD_CONTEXT="$STAGE_DIR" ./up.sh --build
  fi
)

# Kiểm cổng API và hai web đã sẵn sàng.
curl -fsS http://127.0.0.1:18361/actuator/health >/dev/null
curl -fsS -o /dev/null -w '%{http_code}' http://127.0.0.1:18360/ | grep -Eq '^[23]'
curl -fsS -o /dev/null -w '%{http_code}' http://127.0.0.1:18364/ | grep -Eq '^[23]'

echo "[run] seed dữ liệu đầu ca cho $CASE_ARG"
SEED_EXTRA=()
if [ -n "${PERF_SEED_STUDENTS:-}" ]; then
  SEED_EXTRA+=(--students "$PERF_SEED_STUDENTS")
fi
node "$HARNESS_ROOT/perf/seed/realtime.mjs" --case "$CASE_ARG" --base-url http://127.0.0.1:18361 "${SEED_EXTRA[@]}"

mkdir -p "$HARNESS_ROOT/perf/realtime/out"
export PERF_PRODUCT_SHA="$PRODUCT_SHA"
export PERF_CASE="$CASE_ARG"
export PERF_OUT_FILE="${PERF_OUT_FILE:-$HARNESS_ROOT/perf/realtime/out/${SHA_SHORT}-${CASE_ARG}.json}"

cd "$HARNESS_ROOT"
case "$CASE_ARG" in
  hops)
    pnpm --filter @thi360/e2e exec playwright test --config realtime-perf/playwright.config.ts hops.spec.ts "$@"
    ;;
  hops-proxy)
    pnpm --filter @thi360/e2e exec playwright test --config realtime-perf/playwright.config.ts hops.spec.ts -g "@hops-proxy" "$@"
    ;;
  latency)
    pnpm --filter @thi360/e2e exec playwright test --config realtime-perf/playwright.config.ts latency.spec.ts "$@"
    ;;
  load-it-doi)
    PERF_LOAD_CASE=it-doi pnpm --filter @thi360/e2e exec playwright test --config realtime-perf/playwright.config.ts load.spec.ts "$@"
    ;;
  load-don-ghi)
    PERF_LOAD_CASE=don-ghi pnpm --filter @thi360/e2e exec playwright test --config realtime-perf/playwright.config.ts load.spec.ts "$@"
    ;;
esac
