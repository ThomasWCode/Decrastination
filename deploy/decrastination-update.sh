#!/usr/bin/env bash
# Brings the box to the images GitHub Actions last pushed. `up -d` recreates only what's changed, and
# restarts what's stopped, so a run with nothing new does nothing. Run by decrastination-update.timer.
set -euo pipefail
umask 077
cd "${DECRASTINATION_DIR:-/opt/decrastination}"

# One at a time: a slow pull outlasts the timer.
exec 9>.update.lock
flock -n 9 || exit 0

# A rollback, a restore in hand or a missing volume. Never let a timer create a replacement database.
if [ -e .hold ] || [ -e data/.recovering ] || [ ! -s data/decrastination.db ]; then exit 0; fi

# R2 switched off in the app (D-189): the server leaves this file, and Litestream is kept stopped while it's there, stopped first,
# so a pull or an update that fails can't keep it going. Gone, `up -d` starts it again.
if [ -f data/r2-off ]; then
  timeout 60 docker compose stop litestream >/dev/null 2>&1 || true
fi
timeout 300 docker compose pull --quiet
if [ -f data/r2-off ]; then
  timeout 180 docker compose up -d --remove-orphans --wait --wait-timeout 120 server web
else
  timeout 180 docker compose up -d --remove-orphans --wait --wait-timeout 120
fi
docker image prune --force --filter "until=72h" >/dev/null
