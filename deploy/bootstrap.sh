#!/usr/bin/env bash
# Setup of an Ubuntu 24.04 instance on Oracle Cloud. Run from a copy of this folder on the box:
#
#   sudo ./bootstrap.sh                  # install, or update an existing deployment
#   sudo ./bootstrap.sh fresh            # a new installation, only on an empty replica
#   sudo ./bootstrap.sh recover          # rebuild on a replacement host, then follow docs/spec/hosting.md
#
# What it does:
#   1. Installs Docker from Docker's own repository.
#   2. Opens ports 80 and 443 in the instance firewall (Oracle's Ubuntu images ship iptables rules that
#      reject everything but SSH: the cloud security list is not enough on its own).
#   3. Installs /opt/decrastination: the compose file, Litestream's config, the update script, .env.
#   4. Makes MASTER_KEY only for an explicitly fresh installation.
#   5. Turns on unattended security upgrades.
#   6. Keeps an R2 restore isolated until the phone's switch is verified.
set -euo pipefail

if [ "$(id -u)" -ne 0 ]; then
  echo "run with sudo" >&2
  exit 1
fi

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_DIR=/opt/decrastination
OWNER_USER="${SUDO_USER:-ubuntu}"
# The containers' user: the data's owner, whoever logs in.
APP_UID=1000
action="${1:-update}"
case "$action" in
  update|fresh|prepare|reconcile|resume) [ "$#" -le 1 ] || { echo "$action takes no arguments." >&2; exit 1; } ;;
  recover) [ "$#" -le 2 ] || { echo "recover takes only an optional RFC 3339 timestamp." >&2; exit 1; } ;;
  confirm-clear) [ "$#" -eq 2 ] || { echo "confirm-clear needs one archive filename, chat-archive-YYYY-MM.json." >&2; exit 1; } ;;
  *) echo "Use fresh, recover, prepare, reconcile, confirm-clear or resume. See docs/spec/hosting.md." >&2; exit 1 ;;
esac

# The timer takes the same lock. An interrupted recovery needs an explicit next step, even after a reboot.
install -d -m 0750 -o "$OWNER_USER" -g "$OWNER_USER" "$APP_DIR"
exec 9>"$APP_DIR/.update.lock"
flock 9
# shellcheck source=deploy/start.sh
source "$HERE/start.sh"
source "$HERE/release.sh"
if [ -e "$APP_DIR/data/.recovering" ]; then
  cd "$APP_DIR"
  start "$action" "${2:-}"
  exit 0
fi
case "$action" in
  prepare|reconcile|confirm-clear|resume) echo "No recovery in progress." >&2; exit 1 ;;
esac

echo "==> packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq ca-certificates curl gnupg coreutils util-linux openssl python3 unattended-upgrades iptables-persistent

echo "==> docker"
if ! command -v docker >/dev/null 2>&1; then
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  # shellcheck disable=SC1091
  . /etc/os-release
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu ${VERSION_CODENAME} stable" \
    > /etc/apt/sources.list.d/docker.list
  apt-get update -qq
  apt-get install -y -qq docker-ce docker-ce-cli containerd.io docker-compose-plugin
fi
systemctl enable --now docker
usermod -aG docker "$OWNER_USER" || true

echo "==> firewall (instance iptables)"
open_port() {
  local port="$1"
  if ! iptables -C INPUT -p tcp --dport "$port" -m state --state NEW -j ACCEPT 2>/dev/null; then
    # Before Oracle's catch-all REJECT, which is the last rule in INPUT.
    local reject
    reject="$(iptables -L INPUT --line-numbers -n | awk '/REJECT/ {print $1; exit}')"
    if [ -n "$reject" ]; then
      iptables -I INPUT "$reject" -p tcp --dport "$port" -m state --state NEW -j ACCEPT
    else
      iptables -A INPUT -p tcp --dport "$port" -m state --state NEW -j ACCEPT
    fi
  fi
}
open_port 80
open_port 443
if ! iptables -C INPUT -p udp --dport 443 -j ACCEPT 2>/dev/null; then
  reject="$(iptables -L INPUT --line-numbers -n | awk '/REJECT/ {print $1; exit}')"
  iptables -I INPUT "${reject:-1}" -p udp --dport 443 -j ACCEPT
fi
netfilter-persistent save >/dev/null

echo "==> ${APP_DIR}"
install -m 0644 -o "$OWNER_USER" "$HERE/compose.yaml" "$APP_DIR/compose.yaml"
install -m 0644 -o "$OWNER_USER" "$HERE/litestream.yml" "$APP_DIR/litestream.yml"
install -m 0755 -o "$OWNER_USER" "$HERE/decrastination-update.sh" "$APP_DIR/decrastination-update.sh"
install -m 0755 -o "$OWNER_USER" "$HERE/decrastination-replication.sh" "$APP_DIR/decrastination-replication.sh"
install -m 0644 -o "$OWNER_USER" "$HERE/release.sh" "$APP_DIR/release.sh"
install -m 0644 -o "$OWNER_USER" "$HERE/pair_probe.py" "$APP_DIR/pair_probe.py"
install -d -m 0700 -o "$APP_UID" -g "$APP_UID" "$APP_DIR/data"
install -d -m 0700 -o "$APP_UID" -g "$APP_UID" "$APP_DIR/caddy" "$APP_DIR/caddy/data" "$APP_DIR/caddy/config"
if [ ! -f "$APP_DIR/.env" ]; then
  install -m 0600 -o "$OWNER_USER" "$HERE/env.production.example" "$APP_DIR/.env"
  echo "    wrote ${APP_DIR}/.env: fill it in"
fi

echo "==> systemd timer"
install -m 0644 "$HERE/decrastination-update.service" /etc/systemd/system/decrastination-update.service
install -m 0644 "$HERE/decrastination-update.timer" /etc/systemd/system/decrastination-update.timer
install -m 0644 "$HERE/decrastination-replication.service" /etc/systemd/system/decrastination-replication.service
install -m 0644 "$HERE/decrastination-replication.timer" /etc/systemd/system/decrastination-replication.timer
systemctl daemon-reload

echo "==> unattended upgrades"
cat > /etc/apt/apt.conf.d/20auto-upgrades <<'CONF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
APT::Periodic::AutocleanInterval "7";
CONF

# Anything unfilled stops here: the server can't start without them.
if grep -qE '^(GITHUB_CLIENT_ID|GITHUB_CLIENT_SECRET|ALLOWED_GITHUB_USER_ID|R2_ACCOUNT_ID|R2_ACCESS_KEY_ID|R2_SECRET_ACCESS_KEY)=$' "$APP_DIR/.env"; then
  echo
  echo "Fill in ${APP_DIR}/.env, then run this again."
  exit 0
fi

cd "$APP_DIR"
start "$action" "${2:-}"
