#!/usr/bin/env bash
# Dựng stack thi360-perf. Sinh hoặc bổ sung các khóa còn thiếu trong perf/stack/.env.perf
# (bị .gitignore bỏ qua, không in giá trị) và tạo .netprobe/blob.bin.
# Truyền --init-only để chỉ khởi tạo/bổ sung .env.perf mà chưa gọi docker compose up.
set -euo pipefail
cd "$(dirname "$0")"

INIT_ONLY=0
COMPOSE_ARGS=()
for arg in "$@"; do
  if [ "$arg" = "--init-only" ]; then
    INIT_ONLY=1
  else
    COMPOSE_ARGS+=("$arg")
  fi
done

ENV_FILE=.env.perf
node - "$ENV_FILE" <<'EOF'
const fs = require("node:fs");
const { randomBytes } = require("node:crypto");

const envFile = process.argv[2];
const token = (n) => randomBytes(n).toString("base64url");
// Mật khẩu qua chính sách của realm: chữ hoa, chữ thường, số, ký tự đặc biệt.
const password = () => `${token(18)}-Aa1`;
const generators = {
  THI360_DB_PASSWORD: () => token(24),
  THI360_KC_ADMIN_PASSWORD: () => password(),
  THI360_KC_CLIENT_SECRET: () => token(32),
  THI360_KC_MOBILE_CLIENT_SECRET: () => token(32),
  THI360_KC_PLATFORM_CLIENT_SECRET: () => token(32),
  THI360_PLATFORM_PASSWORD: () => password(),
  THI360_CTX_SECRET: () => token(32),
  THI360_PRINCIPAL_KEY: () => token(32),
  THI360_FILE_ENC_KEY: () => randomBytes(32).toString("base64"),
  THI360_TOKEN_PEPPER: () => token(32),
  THI360_S3_SECRET_KEY: () => token(24),
  GRAFANA_ADMIN_PASSWORD: () => password(),
  PERF_USER_PASSWORD: () => password(),
};

const existed = fs.existsSync(envFile);
const existingText = existed ? fs.readFileSync(envFile, "utf8") : "";
const present = new Set();
for (const line of existingText.split(/\r?\n/)) {
  const m = /^([A-Za-z_][A-Za-z0-9_]*)=(.+)$/.exec(line.trim());
  if (m && m[2].trim().length > 0) present.add(m[1]);
}

const added = [];
for (const [key, make] of Object.entries(generators)) {
  if (!present.has(key)) added.push(`${key}=${make()}`);
}

if (!existed) {
  fs.writeFileSync(`${envFile}.tmp`, `${added.join("\n")}\n`, { mode: 0o600 });
  fs.renameSync(`${envFile}.tmp`, envFile);
  console.log(`[up] đã sinh ${envFile}`);
} else if (added.length > 0) {
  const prefix = existingText.length > 0 && !existingText.endsWith("\n") ? "\n" : "";
  fs.writeFileSync(`${envFile}.tmp`, `${existingText}${prefix}${added.join("\n")}\n`, { mode: 0o600 });
  fs.renameSync(`${envFile}.tmp`, envFile);
  console.log(`[up] đã bổ sung ${added.length} khóa còn thiếu vào ${envFile}`);
}
EOF

if [ "$INIT_ONLY" -eq 1 ]; then
  exit 0
fi

if [ ! -f .netprobe/blob.bin ]; then
  mkdir -p .netprobe
  node -e "require('node:fs').writeFileSync('.netprobe/blob.bin', require('node:crypto').randomBytes(16 << 20))"
fi

docker compose -p thi360-perf --env-file "$ENV_FILE" -f docker-compose.perf.yml up -d --wait "${COMPOSE_ARGS[@]}"
