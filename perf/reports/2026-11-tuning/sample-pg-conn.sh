#!/usr/bin/env bash
# Mỗi 5 giây ghi số kết nối PostgreSQL theo datname/usename/state của stack thi360-perf (điều kiện 2 của P2-D-104).
# Dùng: sample-pg-conn.sh <out.tsv> & pg=$!; ...; kill $pg
set -uo pipefail
out="$1"
while true; do
  docker exec thi360-perf-postgres-1 psql -U thi360 -d thi360_perf -At -F $'\t' -c \
    "SELECT extract(epoch FROM now())::bigint, coalesce(datname,'-'), coalesce(usename,'-'), coalesce(state,'-'), count(*)
     FROM pg_stat_activity GROUP BY 2,3,4" >> "$out" 2>/dev/null
  sleep 5
done
