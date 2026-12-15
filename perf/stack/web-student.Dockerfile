# syntax=docker/dockerfile:1
# Ảnh web-student cho stack đo thi360-perf, không phải cấu hình triển khai. Build từ gốc repo.
# Một stage: `next start` chạy trong workspace pnpm (gói workspace được transpile lúc build).
ARG BASE_REGISTRY=mirror.gcr.io/library/
FROM ${BASE_REGISTRY}node:22.23.5-bookworm-slim
WORKDIR /repo
RUN corepack enable && corepack prepare pnpm@10.34.5 --activate
COPY package.json pnpm-workspace.yaml pnpm-lock.yaml turbo.json ./
COPY apps/web-student ./apps/web-student
COPY apps/web-admin ./apps/web-admin
COPY packages ./packages
COPY contracts/mobile/legal ./contracts/mobile/legal
COPY e2e ./e2e
RUN --mount=type=cache,target=/root/.local/share/pnpm/store \
    pnpm install --frozen-lockfile --filter "@thi360/web-student..."
ARG NEXT_PUBLIC_THI360_WEB_URL=http://127.0.0.1:18360
ARG NEXT_PUBLIC_THI360_ADMIN_URL=http://127.0.0.1:18364
ENV NEXT_PUBLIC_THI360_WEB_URL=${NEXT_PUBLIC_THI360_WEB_URL}
ENV NEXT_PUBLIC_THI360_ADMIN_URL=${NEXT_PUBLIC_THI360_ADMIN_URL}
RUN pnpm exec turbo run build --filter=@thi360/web-student
ENV NODE_ENV=production
WORKDIR /repo/apps/web-student
EXPOSE 3000
CMD ["pnpm", "exec", "next", "start", "-p", "3000"]
