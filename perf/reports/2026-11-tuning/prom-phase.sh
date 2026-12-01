#!/usr/bin/env bash
# Số đo Prometheus của một pha (mặc định pha bắt đầu) sau một lượt k6 trên stack thi360-perf.
# Dùng: prom-phase.sh <thời điểm bắt đầu pha, epoch giây> <độ dài pha, giây> > prom-<pha>.json
# Prometheus của stack nghe 127.0.0.1:18363 (perf/stack/docker-compose.perf.yml).
set -euo pipefail
start="$1"; len="$2"
end=$((start + len))
PROM=${PROM:-http://127.0.0.1:18363}
q() {
  local name="$1" expr="$2"
  local res
  res=$(curl -sG "$PROM/api/v1/query" --data-urlencode "query=$expr" --data-urlencode "time=$end")
  printf '{"name":%s,"query":%s,"result":%s}\n' \
    "$(node -e 'console.log(JSON.stringify(process.argv[1]))' "$name")" \
    "$(node -e 'console.log(JSON.stringify(process.argv[1]))' "$expr")" \
    "$(node -e 'const r=JSON.parse(process.argv[1]);console.log(JSON.stringify(r.data?r.data.result.map(x=>({instance:x.metric.instance,job:x.metric.job,value:x.value[1]})):r))' "$res")"
}
w="${len}s"
q hikari_pending_max "max by (job, instance) (max_over_time(hikaricp_connections_pending[$w]))"
q hikari_active_max "max by (job, instance) (max_over_time(hikaricp_connections_active[$w]))"
q hikari_max "max by (job, instance) (hikaricp_connections_max)"
q hikari_timeouts "sum by (job, instance) (increase(hikaricp_connections_timeout_total[$w]))"
q hikari_acquire_mean_s "sum by (job, instance) (increase(hikaricp_connections_acquire_seconds_sum[$w])) / sum by (job, instance) (increase(hikaricp_connections_acquire_seconds_count[$w]))"
q hikari_acquire_max_s "max by (job, instance) (max_over_time(hikaricp_connections_acquire_seconds_max[$w]))"
q generation_rejected "sum by (job, instance) (increase(thi360_generation_rejected_total[$w]))"
q generation_queue_max "max by (job, instance) (max_over_time(thi360_generation_queue_size[$w]))"
q generation_active_max "max by (job, instance) (max_over_time(thi360_generation_active[$w]))"
q generation_mean_s "sum by (job, instance) (increase(thi360_generation_duration_seconds_sum[$w])) / sum by (job, instance) (increase(thi360_generation_duration_seconds_count[$w]))"
q generation_max_s "max by (job, instance) (max_over_time(thi360_generation_duration_seconds_max[$w]))"
q heap_used_max_bytes "max by (job, instance) (max_over_time(sum by (job, instance) (jvm_memory_used_bytes{area=\"heap\"})[$w:5s]))"
q heap_max_bytes "sum by (job, instance) (jvm_memory_max_bytes{area=\"heap\"})"
q tomcat_busy_max "max by (job, instance) (max_over_time(tomcat_threads_busy_threads[$w]))"
