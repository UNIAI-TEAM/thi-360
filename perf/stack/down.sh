#!/usr/bin/env bash
# Gỡ stack thi360-perf; giữ volume trừ khi truyền -v.
set -euo pipefail
cd "$(dirname "$0")"
docker compose --env-file .env.perf -f docker-compose.perf.yml down "$@"
