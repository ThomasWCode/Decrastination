#!/usr/bin/env bash
# Run the real timer decisions with a stand-in for Docker. No network or services.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(mktemp -d)"
trap 'rm -rf -- "${root:?}"' EXIT
cd "$root"
export DECRASTINATION_DIR="$PWD"
mkdir data
printf 'snapshot' > data/decrastination.db
printf running > container
touch .hold
fault=""
flock() { :; }
timeout() { shift; "$@"; }
docker() {
  echo "$*" >> calls
  case "$*" in
    "compose --profile replication up -d --no-deps litestream")
      if [ -e data/.recovering ] || [ -e data/r2-off ] || [ ! -s data/decrastination.db ]; then
        echo "Started without permission" >&2
        exit 4
      fi
      printf running > container
      if [ "$fault" = toggle ]; then touch data/r2-off; fi ;;
    "compose --profile replication stop litestream")
      if [ "$fault" = stop ]; then return 1; fi
      if [ -e container ]; then printf exited > container; fi ;;
    "compose --profile replication ps -a -q litestream")
      if [ -e container ]; then echo container; fi ;;
    "inspect --format {{.State.Status}} container")
      if [ "$fault" = inspect ]; then return 1; fi
      cat container ;;
    *) echo "Unexpected Docker call" >&2; exit 5 ;;
  esac
}
tick() {
  : > calls
  set +e
  (set -e; source "$HERE/decrastination-replication.sh") 2> service-log
  local rc=$?
  set -e
  [ "$rc" -eq "${2:-0}" ] || { cat service-log >&2; exit 1; }
  if [ "$1" != isolated ]; then grep -Eq "^[0-9]{13} $1$" data/r2-state; fi
}

# A hold and a failed stop leave the real state visible. The next check retries.
touch data/r2-off
fault=stop
tick on 1
fault=""
tick off
! grep -q ' up ' calls || exit 1
unlink container
tick off
[ ! -e container ]
unlink data/r2-off
tick on
printf exited > container
tick on
fault=inspect
tick unknown 1
fault=toggle
tick off
grep -q ' up ' calls
grep -q ' stop ' calls

# A replacement or restore never starts replication, even if the switch file is missing.
fault=""
unlink data/r2-state
unlink data/r2-off
touch data/.recovering
printf running > container
tick isolated
[ "$(cat container)" = exited ] && [ ! -e data/r2-state ]
unlink data/decrastination.db
tick isolated
[ ! -e data/r2-state ]
unlink data/.recovering
tick isolated
[ ! -e data/r2-state ]
! grep -q ' up ' calls || exit 1
echo "Checked R2 requests through a hold, failed stop, restart, changed switch and recovery."
