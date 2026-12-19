#!/usr/bin/env bash
# Exercise bootstrap's start decisions in disposable folders. No services, containers or buckets.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$HERE/start.sh"
# The release gate has its own harness. No registry, containers or network in these tests.
choose_pair() { :; }
run_pair() { docker compose up -d server web; }
root="$(mktemp -d)"
trap 'rm -rf -- "${root:?}"' EXIT

fail() { echo "$*" >&2; exit 1; }
systemctl() { echo "systemctl $*" >> calls; }
sync() { :; }
chown() { :; }
flock() { :; }
timeout() { shift; "$@"; }
docker() {
  echo "docker $*" >> calls
  case "$*" in
    *" litestream restore "*)
      [ "$(cat data/.recovering)" = restoring ] || fail "Unprotected restore"
      if [ "$replica" != empty ]; then
        printf 'snapshot' > data/decrastination.db
        if [ "$replica" = interrupted ]; then exit 7; fi
      fi ;;
    *" Recovery verify"|*"server.Recovery verify") [ -e switched ] ;;
    *" up "*) [ ! -e data/.recovering ] || fail "Started during recovery" ;;
  esac
}

folder() {
  mkdir -p "$root/$1/data"
  cd "$root/$1"
  printf 'MASTER_KEY=synthetic\n' > .env
  : > calls
}

# Use a new shell for a failed attempt. Catching a function's exit with 'if' would disable errexit inside it.
refused() {
  set +e
  (set -e; start "$@") 2> refusal
  local rc=$?
  set -e
  [ "$rc" -ne 0 ] || fail "$* should have stopped"
}

isolated() {
  (source "$HERE/decrastination-update.sh")
  if grep -Eq 'compose up|systemctl enable|compose stop litestream|docker image prune' calls; then fail "Recovery was exposed"; fi
}

replica=empty
folder first
export DECRASTINATION_DIR="$PWD"
refused update
isolated
printf 'MASTER_KEY=\n' > .env
(start fresh)
grep -q '^MASTER_KEY=.' .env
grep -q 'compose up' calls
[ ! -e data/.recovering ]

folder healthy
printf 'current' > data/decrastination.db
refused recover
refused fresh
(start update)
grep -q 'compose up' calls
if grep -q ' restore ' calls; then fail "Restored over the existing copy"; fi
[ "$(cat data/decrastination.db)" = current ]

folder recovery
export DECRASTINATION_DIR="$PWD"
printf 'MASTER_KEY=\n' > .env
refused recover
[ ! -s calls ]
grep -q '^MASTER_KEY=$' .env
printf 'MASTER_KEY=synthetic\n' > .env
refused recover
isolated
replica=available
(start recover point)
grep -q 'restore .* -timestamp point' calls
[ "$(cat data/.recovering)" = restored ]
isolated

folder interrupted
export DECRASTINATION_DIR="$PWD"
replica=interrupted
refused recover
replica=available
refused recover
refused update
refused prepare
refused resume
isolated
[ "$(cat data/.recovering)" = restoring ]

folder unexpected
export DECRASTINATION_DIR="$PWD"
replica=available
printf 'MASTER_KEY=\n' > .env
(start fresh)
grep -q '^MASTER_KEY=$' .env
refused update
isolated

folder snapshot
export DECRASTINATION_DIR="$PWD"
(start recover point)
grep -q 'restore .* -timestamp point' calls
refused resume
refused reconcile
refused confirm-clear chat-archive-2001-03.json
refused update
(start prepare)
refused prepare
(start confirm-clear chat-archive-2001-03.json)
grep -q 'server.Recovery confirm-clear chat-archive-2001-03.json' calls
(start reconcile)
grep -q '127.0.0.1:8090:8080 .*server.Recovery reconcile' calls
refused resume
refused update
isolated
touch switched
(start resume)
grep -q 'compose up .* server web$' calls
grep -q 'systemctl disable .*decrastination-replication.timer' calls
grep -q 'systemctl start decrastination-replication.service' calls
! grep -q ' up .*litestream' calls || exit 1
[ ! -e data/.recovering ] && [ -e data/r2-off ]
echo "Bootstrap and restore checks passed."
