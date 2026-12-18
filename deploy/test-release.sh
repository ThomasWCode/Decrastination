#!/usr/bin/env bash
# A local registry, Compose and the network are stand-ins. Exercise the actual selection and handover code.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$HERE/release.sh"
root="$(mktemp -d)"
trap 'rm -rf -- "${root:?}"' EXIT
cd "$root"
mkdir data
touch .env
sync() { :; }
timeout() { shift; "$@"; }
old_web="sha256:$(printf '%064d' 1)"
old_server="sha256:$(printf '%064d' 2)"
new_web="sha256:$(printf '%064d' 3)"
new_server="sha256:$(printf '%064d' 4)"
tagged="$old_web"
broken=""

docker() {
  echo "docker $*" >> calls
  local ref="${!#}"
  case "$*" in
    "pull -q "*)
      if [ "$broken" = registry ] && [[ "$ref" = *-server@* ]]; then return 1; fi ;;
    "image inspect "*RepoDigests*) echo "$registry-web@$tagged" ;;
    "image inspect "*io.decrastination.server*)
      if [[ "$ref" = *"$old_web" ]]; then echo "$old_server"; else echo "$new_server"; fi ;;
    "image inspect "*image.revision*)
      if [ "$broken" = revision ] && [[ "$ref" = *-server@* ]]; then printf '%040d\n' 1; else printf '%040d\n' 2; fi ;;
    "image inspect "*image.version*) echo 1.2.3 ;;
    "image inspect "*".Id"*) echo "${ref#*@}" ;;
    "network create --internal "*|"network rm "*|"rm -fv "*|"compose -f "*config*) : ;;
    "run -d "*) echo preview ;;
    "inspect "*IPAddress*) echo 172.20.0.2 ;;
    "compose ps -q "*) if [ -e "active-$ref" ]; then echo "$ref"; fi ;;
    "inspect "*".Image"*) cat "active-$ref" ;;
    "compose stop web") : > active-web ;;
    "compose up "*)
      if [ "$broken" = actual ] && [ "$ref" = server ]; then echo different > active-server
      else awk -F@ "/-$ref@/{print \$2}" "$override" > "active-$ref"; fi ;;
    *) echo "Unexpected Docker call" >&2; return 1 ;;
  esac
}

python3() {
  echo "check $2" >> calls
  [ "$broken" != "$2" ]
}

rejected() {
  set +e
  (set -e; "$@") 2> refusal
  local rc=$?
  set -e
  [ "$rc" -ne 0 ] || { echo "Unexpected success" >&2; exit 1; }
}

choose_pair
run_pair
[ "$(cat active-server)" = "$old_server" ] && [ "$(cat active-web)" = "$old_web" ]
grep -q '^check preview' calls
grep -q '^docker rm -fv preview' calls
grep -q '^docker network rm' calls
cp "$override" original

# Publishing a new server alone leaves the web alias and the selected pair unchanged.
: > calls
choose_pair
run_pair
cmp original "$override"
! grep -q 'compose stop' calls || exit 1

# The images agree with each other on 1.2.3, but a 1.2.2 pin must not follow a misplaced tag.
tagged="$new_web"
printf 'IMAGE_TAG=1.2.2\n' > .env
rejected choose_pair
grep -q 'version does not match IMAGE_TAG' refusal
cmp original "$override"
[ "$(cat active-server)" = "$old_server" ] && [ "$(cat active-web)" = "$old_web" ]
printf 'IMAGE_TAG=1.2.3\n' > .env

# A missing server, mismatched revision or a broken representative view must leave both running containers alone.
for broken in registry revision preview; do
  rejected choose_pair
  cmp original "$override"
  [ "$(cat active-server)" = "$old_server" ] && [ "$(cat active-web)" = "$old_web" ]
done
broken=""
choose_pair
run_pair
cmp original previous-pair.yaml
[ "$(cat active-server)" = "$new_server" ] && [ "$(cat active-web)" = "$new_web" ]

# The operator checked compatibility before pinning the previous digests.
printf 'IMAGE_TAG=1.2.3\n' > .env
printf '1.2.3 %s %s\n' "$old_server" "$old_web" > pair.pin
choose_pair
run_pair
cmp original "$override"
[ "$(cat active-server)" = "$old_server" ] && [ "$(cat active-web)" = "$old_web" ]

# A failure after the handover starts keeps traffic off and the next run blocked.
unlink pair.pin
choose_pair
broken=actual
rejected run_pair
[ -e .deploying ]
[ ! -s active-web ]
rejected run_pair
echo "Checked release selection, interruption, failure isolation and a compatible rollback."
