#!/usr/bin/env bash
# Dựng stack thi360-perf. Lần đầu sinh perf/stack/.env.perf (bí mật ngẫu nhiên, bị .gitignore bỏ qua)
# và tệp đo băng thông .netprobe/blob.bin. Tham số thêm được chuyển cho `docker compose up`.
set -euo pipefail
cd "$(dirname "$0")"

ENV_FILE=.env.perf
if [ ! -f "$ENV_FILE" ]; then
  node - > "$ENV_FILE.tmp" <<'EOF'
const { randomBytes } = require("node:crypto");
const token = (n) => randomBytes(n).toString("base64url");
// Mật khẩu qua chính sách của realm: chữ hoa, chữ thường, số, ký tự đặc biệt.
const password = () => `${token(18)}-Aa1`;
const env = {
  THI360_DB_PASSWORD: token(24),
  THI360_KC_ADMIN_PASSWORD: password(),
  THI360_KC_CLIENT_SECRET: token(32),
  THI360_KC_MOBILE_CLIENT_SECRET: token(32),
  THI360_KC_PLATFORM_CLIENT_SECRET: token(32),
  THI360_PLATFORM_PASSWORD: password(),
  THI360_CTX_SECRET: token(32),
  THI360_FILE_ENC_KEY: randomBytes(32).toString("base64"),
  THI360_TOKEN_PEPPER: token(32),
  THI360_S3_SECRET_KEY: token(24),
  GRAFANA_ADMIN_PASSWORD: password(),
  PERF_USER_PASSWORD: password(),
};
for (const [k, v] of Object.entries(env)) console.log(`${k}=${v}`);
EOF
  mv "$ENV_FILE.tmp" "$ENV_FILE"
  echo "[up] đã sinh $ENV_FILE"
fi

if [ ! -f .netprobe/blob.bin ]; then
  mkdir -p .netprobe
  node -e "require('node:fs').writeFileSync('.netprobe/blob.bin', require('node:crypto').randomBytes(16 << 20))"
fi

docker compose --env-file "$ENV_FILE" -f docker-compose.perf.yml up -d --wait "$@"
