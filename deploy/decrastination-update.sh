#!/usr/bin/env bash
# Brings the box to the checked image pair. Run by decrastination-update.timer.
set -euo pipefail
umask 077
cd "${DECRASTINATION_DIR:-/opt/decrastination}"

# One at a time: a slow pull outlasts the timer.
exec 9>.update.lock
flock -n 9 || exit 0

# A rollback, a restore in hand or a missing volume. Never let a timer create a replacement database.
if [ -e .hold ] || [ -e .deploying ] || [ -e data/.recovering ] || [ ! -s data/decrastination.db ]; then exit 0; fi

source ./release.sh
choose_pair
run_pair
docker image prune --force --filter "until=72h" >/dev/null
