# syntax=docker/dockerfile:1.7-labs
# LazurOS — a Node service, no frontend. Built from the REPO ROOT context so the pnpm
# workspace resolves (see the root docker-compose.yml).
FROM node:20-slim AS builder
RUN apt-get update && apt-get install -y --no-install-recommends python3 make g++ && rm -rf /var/lib/apt/lists/*
# io_uring off: it breaks pnpm's file copies on ZFS (see apps/kouros/Dockerfile).
ENV UV_USE_IO_URING=0
RUN corepack enable
WORKDIR /repo

# Manifests first, so a source edit reuses the install layer.
COPY pnpm-lock.yaml pnpm-workspace.yaml .npmrc package.json ./
COPY --parents **/package.json ./
RUN pnpm install --frozen-lockfile --filter @jkos/lazuros-backend...

COPY packages/ packages/
COPY apps/lazuros/backend apps/lazuros/backend
RUN pnpm --filter @jkos/lazuros-backend deploy --prod /out

FROM node:20-slim
WORKDIR /app
COPY --from=builder /out /app
RUN mkdir -p /data

ENV NODE_ENV=production \
    PORT=3012 \
    DB_PATH=/data/lazuros.db
EXPOSE 3012

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s \
  CMD node -e "fetch('http://localhost:3012/health').then(r=>r.ok?process.exit(0):process.exit(1)).catch(()=>process.exit(1))"

CMD ["node", "server.js"]
