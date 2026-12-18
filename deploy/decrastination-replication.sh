#!/usr/bin/env bash
# This timer is independent of image updates and their holds. A recovery keeps replication off.
set -euo pipefail
umask 077
cd "${DECRASTINATION_DIR:-/opt/decrastination}"
exec 8>.replication.lock
flock -n 8 || exit 0

ready() { [ ! -e data/.recovering ] && [ -s data/decrastination.db ]; }
requested() { ready && [ ! -e data/r2-off ]; }
compose() { timeout 45 docker compose --profile replication "$@"; }

observed() {
  local id state
  id="$(compose ps -a -q litestream)" || return 1
  if [ -z "$id" ]; then echo off; return; fi
  state="$(timeout 10 docker inspect --format '{{.State.Status}}' "$id")" || return 1
  case "$state" in
    running) echo on ;;
    exited|created|dead) echo off ;;
    *) return 1 ;;
  esac
}

failed=0
if requested; then
  compose up -d --no-deps litestream || failed=1
fi
# Recheck after a slow start. Never assume that a stop succeeded.
if ! requested; then
  compose stop litestream || failed=1
fi
state="$(observed)" || state=unknown
if ready; then
  report="$(mktemp data/.r2-state.XXXXXX)"
  printf '%s %s\n' "$(date +%s000)" "$state" > "$report"
  chmod 0644 "$report"
  mv -T "$report" data/r2-state
fi
if requested; then wanted=on; else wanted=off; fi
if [ "$state" != "$wanted" ] || [ "$failed" != 0 ]; then
  echo "Litestream requested $wanted, observed $state. Check Docker and the next timer run." >&2
  exit 1
fi
