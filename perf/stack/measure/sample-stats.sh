#!/usr/bin/env bash
# Lấy mẫu CPU/RAM liên tục (luồng của `docker stats`, ~1 giây mỗi mẫu) của mọi container thi360-perf-*,
# kể cả container k6 khởi động sau, vào tệp JSONL cho tới khi bị dừng bằng `kill <pid>`.
# Dùng: sample-stats.sh <tệp-ra.jsonl> & sampler=$!; …; kill $sampler
set -u
out="$1"
# Một tiến trình jq cho cả lượt (mỗi dòng một tiến trình không theo kịp ~56 dòng/giây); `ts` là giờ jq đọc dòng.
docker stats --format '{{json .}}' 2>/dev/null > >(
  grep --line-buffered -o '{.*}' \
    | jq -c --unbuffered 'select(.Name | startswith("thi360-perf-"))
        | {ts: (now | todate), name: .Name, cpu: (.CPUPerc | rtrimstr("%") | tonumber), mem: .MemUsage}' >> "$out"
) &
stats=$!
# Bash chỉ chạy trap khi lệnh tiền cảnh trả quyền, nên chờ bằng `wait` (bị tín hiệu cắt ngang) thay vì chạy pipeline ở tiền cảnh.
# Dừng docker stats thì grep và jq nhận EOF và tự thoát.
trap 'kill "$stats" 2>/dev/null' TERM INT EXIT
wait "$stats"
