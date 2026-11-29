#!/usr/bin/env bash
# Lấy mẫu CPU/RAM liên tục (luồng của `docker stats`, ~1 giây mỗi mẫu) của mọi container thi360-perf-*,
# kể cả container k6 khởi động sau, vào tệp JSONL cho tới khi bị dừng.
# Dùng: sample-stats.sh <tệp-ra.jsonl>
set -u
# Dừng cả pipeline (docker stats) khi bị kill.
trap 'trap - TERM; kill 0' TERM INT
out="$1"
docker stats --format '{{json .}}' 2>/dev/null \
  | grep --line-buffered -o '{.*}' \
  | grep --line-buffered '"Name":"thi360-perf-' \
  | while IFS= read -r line; do
      printf '%s' "$line" | jq -c --arg ts "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
        '{ts: $ts, name: .Name, cpu: (.CPUPerc | rtrimstr("%") | tonumber), mem: .MemUsage}' >> "$out"
    done
