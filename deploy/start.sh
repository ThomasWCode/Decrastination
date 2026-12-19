#!/usr/bin/env bash
# Sourced by bootstrap.sh, in /opt/decrastination when called, with the timer's lock held.

stop_start() {
  echo "$*" >&2
  exit 1
}

start_services() {
  run_pair refresh
  systemctl enable --now decrastination-replication.timer decrastination-update.timer
  systemctl start decrastination-replication.service
  echo "Check the image pair, /api/health, the protocol, sync and a representative page."
}

# A fixed container name prevents a verify racing a reconciliation left running after an SSH disconnect.
# The image must have this entry point. An older image must never interpret an unknown option as an ordinary start.
recovery() {
  local -a port=()
  if [ "$1" = reconcile ]; then port=(-p 127.0.0.1:8090:8080); fi
  docker compose run --rm --no-deps --name decrastination-recovery "${port[@]}" --entrypoint java server \
    -Xmx1g -cp /app/server.jar com.thomaswcode.decrastination.server.Recovery "$@"
}

phase() {
  printf '%s\n' "$1" > data/.recovering.next
  mv data/.recovering.next data/.recovering
  sync -f data
}

start() {
  local action="$1" stamp="${2:-}" first
  local -a restore=()
  [ ! -e .hold ] && [ ! -e .deploying ] || stop_start "Deployment held. Check .hold and .deploying first."
  if [ "$action" = recover ] && [ -f data/.recovering ] && [ "$(cat data/.recovering)" = restoring ]; then
    # A failed lookup can leave the guard alone. Keep it in place throughout the retry.
    first="$(find data -mindepth 1 ! -path data/.recovering -print -quit)"
    [ -z "$first" ] || stop_start "A partial restore may exist. Preserve this copy and use an empty replacement."
  elif [ -e data/.recovering ]; then
    case "$action:$(cat data/.recovering)" in
      prepare:restored)
        recovery prepare
        phase prepared
        echo "Check outbox IDs and compare both copies before running reconcile."
        ;;
      reconcile:prepared) recovery reconcile ;;
      confirm-clear:prepared) recovery confirm-clear "$2" ;;
      resume:prepared)
        recovery verify
        unlink data/.recovering
        start_services
        ;;
      *) stop_start "Recovery in progress. Check data/.recovering and follow docs/spec/hosting.md." ;;
    esac
    return
  elif [ "$action" = update ]; then
    [ -s data/decrastination.db ] || stop_start "No database. Use recover with the original key, or fresh for a new installation."
    choose_pair
    start_services
    return
  else
    [ "$action" = fresh ] || [ "$action" = recover ] || stop_start "No recovery in progress."
    first="$(find data -mindepth 1 -print -quit)"
    [ -z "$first" ] || stop_start "Keep the existing data. Use an empty replacement host."
  fi
  if [ "$action" = fresh ]; then
    restore+=(-if-replica-exists)
  else
    grep -qE '^MASTER_KEY=.+' .env || stop_start "Set the original MASTER_KEY before recovery."
    if [ -n "$stamp" ]; then restore+=(-timestamp "$stamp"); fi
  fi
  systemctl disable --now decrastination-update.timer decrastination-replication.timer
  (
    # Wait for any last timer run before removing the stack and marking the replacement.
    exec 8>.replication.lock
    flock 8
    # Compose interpolates the server's key even for a Litestream-only restore. No server starts in this shell.
    if [ "$action" = fresh ]; then export MASTER_KEY=unused; fi
    docker compose --profile replication down
    if [ ! -e data/.recovering ]; then choose_pair; fi
    docker compose --profile replication pull --quiet litestream
    phase restoring
    docker compose --profile replication run --rm --no-deps litestream restore -config /etc/litestream.yml "${restore[@]}" /data/decrastination.db
  )
  if [ "$action" = fresh ] && [ ! -e data/decrastination.db ]; then
    if grep -q '^MASTER_KEY=$' .env; then
      local updated
      updated="$(mktemp .env.XXXXXX)"
      openssl rand -base64 32 | awk 'NR==1 { key=$0; next } /^MASTER_KEY=$/ { $0="MASTER_KEY=" key } { print }' - .env > "$updated"
      chown --reference=.env "$updated"
      mv "$updated" .env
      echo "Keep a copy of MASTER_KEY off the box."
    fi
    grep -qE '^MASTER_KEY=.+' .env || stop_start "No master key for the new server."
    unlink data/.recovering
    start_services
    return
  fi
  [ -s data/decrastination.db ] || stop_start "No complete database. Keep this copy isolated."
  # The old box's replication switch isn't in the database. Leave it off until explicitly enabled.
  touch data/r2-off
  phase restored
  echo "Snapshot isolated. Set the original MASTER_KEY in .env and keep a separate copy before running prepare."
}
