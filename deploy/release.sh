#!/usr/bin/env bash
# Sourced in the deployment directory with the update lock held. The web tag is the only moving pointer.
registry=ghcr.io/thomaswcode/decrastination
override=compose.override.yaml

refuse_pair() {
  echo "$*" >&2
  exit 1
}

verify_pins() {
  [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || refuse_pair "Invalid release version"
  [[ "$server" =~ ^sha256:[0-9a-f]{64}$ && "$web" =~ ^sha256:[0-9a-f]{64}$ ]] || refuse_pair "Incomplete image pair"
}

label() {
  docker image inspect --format "{{ index .Config.Labels \"$2\" }}" "$1"
}

address() {
  docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$1"
}

# Neither credentials nor production mounts enter this network. Test mode refuses a domain and runs no scheduler.
preview_pair() (
  local network="decrastination-check-$BASHPID"
  local api="" site=""
  docker network create --internal "$network" >/dev/null
  cleanup_preview() {
    if [ -n "$site" ]; then docker rm -fv "$site" >/dev/null 2>&1 || true; fi
    if [ -n "$api" ]; then docker rm -fv "$api" >/dev/null 2>&1 || true; fi
    docker network rm "$network" >/dev/null
  }
  trap cleanup_preview EXIT
  api="$(docker run -d --network "$network" --network-alias server \
    -e DECRASTINATION_TEST=1 -e DATA_DIR=/tmp/state "$registry-server@$server")"
  site="$(docker run -d --network "$network" -e DOMAIN=:80 "$registry-web@$web")"
  python3 pair_probe.py preview "$(address "$site")" "$version"
)

choose_pair() {
  local tag version server web image refs ref revision current unchanged=false pinned=false
  tag="$(awk -F= '/^IMAGE_TAG=/{print $2}' .env)"
  tag="${tag:-latest}"
  [[ "$tag" =~ ^[A-Za-z0-9_.-]+$ ]] || refuse_pair "Invalid IMAGE_TAG"
  if [ -f pair.pin ]; then
    # For a verified rollback, including an older pair from before the revision labels.
    pinned=true
    read -r version server web < pair.pin
    [ "$tag" = "$version" ] || refuse_pair "Check pair.pin against IMAGE_TAG"
    verify_pins
    timeout 150 docker pull -q "$registry-web@$web" >/dev/null
  else
    image="$registry-web:pair-$tag"
    timeout 150 docker pull -q "$image" >/dev/null
    refs="$(docker image inspect --format '{{range .RepoDigests}}{{println .}}{{end}}' "$image")"
    web=""
    for ref in $refs; do
      if [[ "$ref" = "$registry-web@"* ]]; then web="${ref#*@}"; break; fi
    done
    [[ "$web" =~ ^sha256:[0-9a-f]{64}$ ]] || refuse_pair "The web image has no digest"
    image="$registry-web@$web"
    server="$(label "$image" io.decrastination.server)"
    version="$(label "$image" org.opencontainers.image.version)"
    revision="$(label "$image" org.opencontainers.image.revision)"
    verify_pins
    if [[ "$tag" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$tag" != "$version" ]]; then
      refuse_pair "Release version does not match IMAGE_TAG"
    fi
    [[ "$revision" =~ ^[0-9a-f]{40}$ ]] || refuse_pair "Missing revision"
  fi

  if [ -e "$override" ]; then
    current="$(awk '/^# Decrastination pair /{print $4}' "$override")"
    [[ "$current" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || refuse_pair "Preserve the existing Compose override before installing a release"
    if [ "$pinned" = false ]; then
      printf '%s\n%s\n' "$current" "$version" | sort -V -C || refuse_pair "An older release needs an explicit pair.pin"
    fi
  fi
  printf '# Decrastination pair %s\nservices:\n  server:\n    image: %s-server@%s\n  web:\n    image: %s-web@%s\n' \
    "$version" "$registry" "$server" "$registry" "$web" > .next-pair
  if cmp -s .next-pair "$override"; then
    # A local prune can leave the selection intact but remove the images. The web image was pulled above.
    if docker image inspect --format '{{.Id}}' "$registry-server@$server" "$registry-web@$web" >/dev/null 2>&1; then return; fi
    unchanged=true
  fi
  timeout 150 docker pull -q "$registry-server@$server" >/dev/null
  if [ "$pinned" = false ]; then
    [ "$(label "$registry-server@$server" org.opencontainers.image.revision)" = "$revision" ] || refuse_pair "Revision mismatch"
    [ "$(label "$registry-server@$server" org.opencontainers.image.version)" = "$version" ] || refuse_pair "Version mismatch"
  fi
  docker compose -f compose.yaml -f .next-pair config --quiet
  preview_pair
  [ ! -e .hold ] && [ ! -e data/.recovering ] || refuse_pair "Deployment held"
  # Recovering this same pair must not replace the last rollback target with itself.
  if [ "$unchanged" = true ]; then return; fi
  if [ -f "$override" ]; then cp "$override" previous-pair.yaml; fi
  chmod 0644 .next-pair
  mv .next-pair "$override"
  sync -f .
}

running_image() {
  local container
  container="$(docker compose ps -q "$1")" || return 1
  [ -n "$container" ] && docker inspect --format '{{.Image}}' "$container"
}

run_pair() {
  local server web version api site
  [ ! -e .hold ] && [ ! -e .deploying ] && [ ! -e data/.recovering ] || refuse_pair "Deployment held"
  version="$(awk '/^# Decrastination pair /{print $4}' "$override")"
  server="$(awk -F@ '/-server@/{ print $2 }' "$override")"
  web="$(awk -F@ '/-web@/{ print $2 }' "$override")"
  verify_pins
  api="$(docker image inspect --format '{{.Id}}' "$registry-server@$server")"
  site="$(docker image inspect --format '{{.Id}}' "$registry-web@$web")"
  [ -n "$api" ] && [ -n "$site" ] || refuse_pair "Missing images"
  if [ "$(running_image server)" = "$api" ] && [ "$(running_image web)" = "$site" ]; then
    # An explicit bootstrap rerun also picks up changes to .env or Compose.
    if [ "${1:-}" = refresh ]; then docker compose up -d --wait --wait-timeout 120 server web; fi
    return
  fi

  # The two servers cannot share writable SQLite. Stop public traffic only for the final changeover.
  touch .deploying
  sync -f .
  timeout 60 docker compose stop web
  timeout 180 docker compose up -d --no-deps --wait --wait-timeout 120 server
  [ "$(running_image server)" = "$api" ] || refuse_pair "Unexpected running server"
  python3 pair_probe.py server "$(address "$(docker compose ps -q server)")" "$version"
  timeout 60 docker compose up -d --no-deps --wait web
  if [ "$(running_image web)" != "$site" ]; then
    docker compose stop web
    refuse_pair "Unexpected running website"
  fi
  unlink .deploying
}
