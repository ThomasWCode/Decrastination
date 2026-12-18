#!/usr/bin/env bash
# Sourced by bootstrap.sh, in /opt/decrastination when called, with the timer's lock held.

stop_start() {
  echo "$*" >&2
  exit 1
}

start_services() {
  if [ -e data/r2-off ]; then
    docker compose stop litestream
    docker compose up -d --wait --wait-timeout 120 server web
  else
    docker compose up -d --wait --wait-timeout 120
  fi
  systemctl enable --now decrastination-update.timer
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
  [ ! -e .hold ] || stop_start "Deployment held. Check .hold first."
  if [ -e data/.recovering ]; then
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
  fi

  if [ "$action" = update ]; then
    [ -s data/decrastination.db ] || stop_start "No database. Use recover with the original key, or fresh for a new installation."
    docker compose pull --quiet
    start_services
    return
  fi
  [ "$action" = fresh ] || [ "$action" = recover ] || stop_start "No recovery in progress."
  first="$(find data -mindepth 1 -print -quit)"
  [ -z "$first" ] || stop_start "Keep the existing data. Use an empty replacement host."
  if [ "$action" = fresh ]; then
    if grep -q '^MASTER_KEY=$' .env; then
      local updated
      updated="$(mktemp .env.XXXXXX)"
      openssl rand -base64 32 | awk 'NR==1 { key=$0; next } /^MASTER_KEY=$/ { $0="MASTER_KEY=" key } { print }' - .env > "$updated"
      chown --reference=.env "$updated"
      mv "$updated" .env
      echo "Keep a copy of MASTER_KEY off the box."
    fi
    # A genuine empty replica is the only successful restore that may leave no database.
    restore+=(-if-replica-exists)
  elif [ -n "$stamp" ]; then
    restore+=(-timestamp "$stamp")
  fi
  grep -qE '^MASTER_KEY=.+' .env || stop_start "Set the original MASTER_KEY before recovery."
  systemctl disable --now decrastination-update.timer
  docker compose down
  docker compose pull --quiet
  phase restoring
  docker compose run --rm --no-deps litestream restore -config /etc/litestream.yml "${restore[@]}" /data/decrastination.db
  if [ "$action" = fresh ] && [ ! -e data/decrastination.db ]; then
    unlink data/.recovering
    start_services
    return
  fi
  [ -s data/decrastination.db ] || stop_start "No complete database. Keep this copy isolated."
  # The old box's replication switch isn't in the database. Leave it off until explicitly enabled.
  touch data/r2-off
  phase restored
  echo "Snapshot isolated. Check the original key and keep a separate copy before running prepare."
}
