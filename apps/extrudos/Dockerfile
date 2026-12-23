# syntax=docker/dockerfile:1.7-labs
# ExtrudOS — Vite SPA + Node backend in one image. Built from the REPO ROOT context
# (see root docker-compose.yml) so the pnpm workspace (@jkos/*) resolves. Mirrors the
# reference app's Dockerfile (apps/beigeboard/Dockerfile); the COPY --parents directive
# above enables the manifest-only dependency layer.
FROM node:20-slim AS builder
RUN apt-get update && apt-get install -y --no-install-recommends python3 make g++ && rm -rf /var/lib/apt/lists/*
# io_uring off: Node/libuv io_uring throws spurious EAGAIN on copyfile under ZFS
# (TrueNAS SCALE) — it broke pnpm install mid-build with ERR_PNPM_EAGAIN.
ENV UV_USE_IO_URING=0
RUN corepack enable
WORKDIR /repo

ARG VITE_JKOS_AUTH_URL=https://auth.jkos.net
ARG VITE_BASE=/
ARG VITE_API_URL=
ENV VITE_JKOS_AUTH_URL=$VITE_JKOS_AUTH_URL \
    VITE_BASE=$VITE_BASE \
    VITE_API_URL=$VITE_API_URL

# ── Dependency layer ──────────────────────────────────────────────────────────
# Copy the lockfile + every workspace manifest first (COPY --parents keeps each
# package.json at its path) and install before any source, so the install layer is
# reused from cache on source-only rebuilds.
COPY pnpm-lock.yaml pnpm-workspace.yaml .npmrc package.json ./
COPY --parents **/package.json ./
RUN pnpm install --frozen-lockfile --filter @jkos/extrudos... --filter @jkos/extrudos-backend...

# ── Backend bundle (isolated so it caches across frontend edits) ──────────────
# `pnpm deploy` materializes the backend + its workspace deps into /out. Its deps are
# @jkos/weave/server (which transitively pulls @jkos/auth-client + @jkos/design) and
# @jkos/suite-manifest (required by discovery.js AND transitively by @jkos/weave) and
# @jkos/files (a dep of @jkos/weave — its server/mediaRoutes.js requires it at module
# load) — all their source must be present or the bundle has the package.json but not
# the source (MODULE_NOT_FOUND at boot). Running deploy BEFORE the frontend keeps cache.
COPY packages/auth-middleware packages/auth-middleware
COPY packages/weave packages/weave
COPY packages/files packages/files
COPY packages/auth-client packages/auth-client
COPY packages/design packages/design
COPY packages/suite-manifest packages/suite-manifest
COPY apps/extrudos/backend apps/extrudos/backend
RUN pnpm --filter @jkos/extrudos-backend deploy --prod /out

# ── Frontend source + build last (a UI edit busts only this step) ─────────────
COPY . .
# Re-sync after source is present: with inject-workspace-packages (.npmrc), pnpm
# hardlinks COPIES (not symlinks) of any workspace dep that declares peerDependencies
# — e.g. @jkos/weave or @jkos/cards (both peer on react). The dependency layer above
# ran with only manifests present, so an injected dep is frozen with just its
# package.json and no src/, and `tsc -b` then fails TS2307 'Cannot find module …'.
# This re-install re-injects from the now-present source (store is warm → seconds);
# plain symlinked deps (ui/design/auth-client) are unaffected. Keep this step even if
# the app starts with no injected dep — the moment it adds @jkos/weave the build needs
# it. `pnpm check:docker` (in pnpm test:contracts) fails red if it's missing.
RUN pnpm install --frozen-lockfile --filter @jkos/extrudos...
RUN pnpm --filter @jkos/extrudos build

FROM node:20-slim
# ffmpeg turns the printer's H.264 camera stream into pictures.
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg && rm -rf /var/lib/apt/lists/*
WORKDIR /app
# The failed-print detector (Obico's model, AGPL-3.0, 200 MB): fetched at build time, pinned by
# hash, never kept in this repo. No GPU: it runs on the server's processor.
ADD --checksum=sha256:0a6ebd8e30dbf6a450c50f9c0a5406f04ba7eb1c99fd5996e888c78bb383b9aa --chmod=644 https://github.com/TheSpaghettiDetective/obico-server/releases/download/ml-models-2026-11-23/model-weights-5a6b1be1fa.onnx /opt/failure.onnx
COPY --from=builder /out /app
COPY --from=builder /repo/apps/extrudos/dist /app/dist

ENV NODE_ENV=production \
    PORT=3013 \
    DB_PATH=/data/extrudos.db \
    STATIC_DIR=/app/dist \
    DETECTOR_MODEL=/opt/failure.onnx
EXPOSE 3013

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s \
  CMD node -e "fetch('http://localhost:3013/health').then(r=>r.ok?process.exit(0):process.exit(1)).catch(()=>process.exit(1))"

CMD ["node", "server.js"]
