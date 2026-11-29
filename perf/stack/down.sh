#!/usr/bin/env bash
# Gỡ stack thi360-perf theo tên project (không cần .env.perf); giữ volume trừ khi truyền -v.
set -euo pipefail
docker compose -p thi360-perf down "$@"
