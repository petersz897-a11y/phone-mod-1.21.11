#!/usr/bin/env bash
# Sets up a public CraftPhone account server on an empty Ubuntu 24.04 VPS, or updates it (run it again with a newer jar).
# As root, with craftphone-backend.jar beside this script:
#   ./setup.sh phone.example.com              everybody can create an account
#   ./setup.sh phone.example.com MY-CODE      new accounts need this invite code ("" takes a code away again)
# The domain's A record has to point to this VPS first. Only SSH, 80 and 443 are open afterwards.
set -euo pipefail
domain=${1:-}
[[ $domain =~ ^([a-z0-9-]+\.)+[a-z]{2,}$ ]] || { echo "usage: $0 <domain, in small letters> [invite code]"; exit 2; }
[ "$EUID" = 0 ] || { echo "run this as root (sudo $0 $domain)"; exit 2; }
. /etc/os-release; [ "$ID $VERSION_ID" = "ubuntu 24.04" ] || { echo "made for Ubuntu 24.04, this is $PRETTY_NAME"; exit 2; }
jar=$(cd "$(dirname "$0")" && pwd)/craftphone-backend.jar
[ -f "$jar" ] || { echo "put craftphone-backend.jar beside this script"; exit 2; }
home=/opt/craftphone; env=/etc/craftphone.env; backup=/etc/cron.daily/craftphone-backup
saved() { [ ! -f $env ] || sed -n "s/^$1=//p" $env; }
invite=${2-$(saved CRAFTPHONE_INVITE_CODE)}
[[ $invite =~ ^[A-Za-z0-9_-]{0,100}$ ]] || { echo "invite code: letters, digits, - and _ only"; exit 2; }

echo "== programs"
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get install -qy openjdk-21-jre-headless postgresql caddy ufw cron curl openssl unattended-upgrades

echo "== database"
id craftphone >/dev/null 2>&1 || useradd --system --home-dir $home --shell /usr/sbin/nologin craftphone
password=$(saved CRAFTPHONE_DB_PASSWORD); [ -n "$password" ] || password=$(openssl rand -hex 24)
sql() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qtA "$@"; }
[ "$(sql -c "SELECT 1 FROM pg_roles WHERE rolname='craftphone'")" = 1 ] || sql -c "CREATE ROLE craftphone LOGIN"
sql <<<"ALTER ROLE craftphone PASSWORD '$password'" # by stdin: arguments are visible to other users
[ "$(sql -c "SELECT 1 FROM pg_database WHERE datname='craftphone'")" = 1 ] || sql -c "CREATE DATABASE craftphone OWNER craftphone"
(umask 077; cat > $env.new <<X
CRAFTPHONE_DB_URL=jdbc:postgresql://127.0.0.1:5432/craftphone
CRAFTPHONE_DB_USER=craftphone
CRAFTPHONE_DB_PASSWORD=$password
CRAFTPHONE_INVITE_CODE=$invite
SERVER_ADDRESS=127.0.0.1
PORT=8080
X
)
mv $env.new $env

echo "== daily backup, 14 days, in /var/backups/craftphone"
install -d -m 700 /var/backups/craftphone
cat > $backup <<'X'
#!/bin/bash
set -euo pipefail; umask 077
f=/var/backups/craftphone/$(date +%F-%H%M%S).dump
runuser -u postgres -- pg_dump -Fc craftphone > "$f.part"
mv "$f.part" "$f"
find /var/backups/craftphone -type f -mtime +14 -delete
X
chmod 755 $backup
[ ! -f $home/craftphone-backend.jar ] || $backup # an update changes the database: keep the state before it

echo "== server"
install -d -m 755 $home
install -m 644 "$jar" $home/craftphone-backend.jar
cat > /etc/systemd/system/craftphone.service <<X
[Unit]
Description=CraftPhone account server
After=network-online.target postgresql.service
Wants=network-online.target
[Service]
User=craftphone
EnvironmentFile=$env
WorkingDirectory=$home
ExecStart=/usr/bin/java -XX:MaxRAMPercentage=50 -jar $home/craftphone-backend.jar
SuccessExitStatus=143
Restart=always
RestartSec=5
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
PrivateTmp=true
[Install]
WantedBy=multi-user.target
X
systemctl daemon-reload
systemctl enable -q craftphone
systemctl restart craftphone

echo "== firewall and https"
mkdir -p /run/sshd # sshd -T needs it, and it is missing until the first login
ports=$(sshd -T | awk '$1 == "port" {print $2}')
[ -n "$ports" ] || { echo "can't tell the SSH port: not switching the firewall on, you would be locked out"; exit 1; }
for p in $ports; do ufw allow "$p/tcp" >/dev/null; done
ufw allow 80/tcp >/dev/null; ufw allow 443 >/dev/null
ufw --force enable
# Caddy gets the certificate, and replaces the X-Forwarded-For header that a visitor sends: the login limits count by it.
printf '%s {\n\treverse_proxy 127.0.0.1:8080\n}\n' "$domain" > /etc/caddy/Caddyfile
systemctl enable -q caddy
systemctl restart caddy

up() { for _ in $(seq "$2"); do curl -fsS -m 5 "$1" 2>/dev/null | grep -q '"UP"' && return; sleep 2; done; return 1; }
up http://127.0.0.1:8080/actuator/health/readiness 60 || { echo "THE SERVER DID NOT START:"; journalctl -u craftphone -n 40 --no-pager; exit 1; }
up "https://$domain/actuator/health" 45 || { echo "The server runs, but https://$domain does not answer. Does the domain's A record point to this VPS? Then: journalctl -u caddy -n 40"; exit 1; }
echo "READY: https://$domain ($([ -n "$invite" ] && echo "with invite code" || echo "open to everybody"))"
