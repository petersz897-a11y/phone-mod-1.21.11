#!/usr/bin/env bash
# Sets up a public PhoneOS account server on an empty Ubuntu 24.04 VPS (Intel, AMD or Arm), or updates it (run it again with a newer jar).
# As root, with craftphone-backend.jar beside this script:
#   ./setup.sh phone.example.com              everybody can create an account
#   ./setup.sh phone.example.com MY-CODE      new accounts need this invite code ("" takes a code away again)
#   ./setup.sh auto                           without a domain: uses the free name 1-2-3-4.sslip.io, made from this VPS's address 1.2.3.4
# A domain's A record has to point to this VPS first. Open afterwards: SSH, 80 and 443 (https), 3478 and UDP 49152-49999 (calls between
# players whose networks allow no direct connection). A firewall at the provider has to let the same ports through.
set -euo pipefail
domain=${1:-}
[[ $domain = auto || $domain =~ ^([a-z0-9-]+\.)+[a-z]{2,}$ ]] || { echo "usage: $0 <domain, in small letters, or auto> [invite code]"; exit 2; }
[ "$EUID" = 0 ] || { echo "run this as root (sudo $0 $domain)"; exit 2; }
. /etc/os-release; [ "$ID $VERSION_ID" = "ubuntu 24.04" ] || { echo "made for Ubuntu 24.04, this is $PRETTY_NAME"; exit 2; }
jar=$(cd "$(dirname "$0")" && pwd)/craftphone-backend.jar
[ -f "$jar" ] || { echo "put craftphone-backend.jar beside this script"; exit 2; }
home=/opt/craftphone; env=/etc/craftphone.env; backup=/etc/cron.daily/craftphone-backup
saved() { [ ! -f $env ] || sed -n "s/^$1=//p" $env; }
invite=${2-$(saved CRAFTPHONE_INVITE_CODE)}
[[ $invite =~ ^[A-Za-z0-9_-]{0,100}$ ]] || { echo "invite code: letters, digits, - and _ only"; exit 2; }

# Oracle's Ubuntu images bring their own iptables rules, which refuse everything but SSH; ufw doesn't go with them.
oracle=; [ ! -f /etc/iptables/rules.v4 ] || oracle=1

echo "== memory"
if [ "$(awk '/MemTotal/ {print int($2 / 1024)}' /proc/meminfo)" -lt 1900 ] && [ -z "$(swapon --noheadings)" ]; then
  [ -f /swapfile ] || { fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile >/dev/null; }
  swapon /swapfile
  grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

echo "== programs"
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get install -qy openjdk-21-jre-headless postgresql caddy coturn cron curl openssl unattended-upgrades $([ -n "$oracle" ] || echo ufw)

echo "== address"
ipv4='^[0-9]+(\.[0-9]+){3}$'
public=$(curl -4fsS -m 10 https://api.ipify.org || curl -4fsS -m 10 https://checkip.amazonaws.com || true)
[[ $public =~ $ipv4 ]] || { echo "can't tell this VPS's public IPv4 address (no internet?)"; exit 1; }
private=$(ip -4 route get 1.1.1.1 | sed -n 's/.* src \([0-9.]*\).*/\1/p')
[[ $private =~ $ipv4 ]] || { echo "can't tell this VPS's own IPv4 address"; exit 1; }
[ "$domain" != auto ] || domain=${public//./-}.sslip.io
getent ahostsv4 "$domain" | grep -q "^$public " || { echo "$domain does not lead to this VPS ($public). Set its A record, wait a few minutes and run this again."; exit 1; }

echo "== database"
systemctl enable -q --now postgresql
id craftphone >/dev/null 2>&1 || useradd --system --home-dir $home --shell /usr/sbin/nologin craftphone
password=$(saved CRAFTPHONE_DB_PASSWORD); [ -n "$password" ] || password=$(openssl rand -hex 24)
sql() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qtA "$@"; }
[ "$(sql -c "SELECT 1 FROM pg_roles WHERE rolname='craftphone'")" = 1 ] || sql -c "CREATE ROLE craftphone LOGIN"
sql <<<"ALTER ROLE craftphone PASSWORD '$password'" # by stdin: arguments are visible to other users
[ "$(sql -c "SELECT 1 FROM pg_database WHERE datname='craftphone'")" = 1 ] || sql -c "CREATE DATABASE craftphone OWNER craftphone"
turn=$(saved CRAFTPHONE_TURN_SECRET); [ -n "$turn" ] || turn=$(openssl rand -hex 32)
(umask 077; cat > $env.new <<X
CRAFTPHONE_DB_URL=jdbc:postgresql://127.0.0.1:5432/craftphone
CRAFTPHONE_DB_USER=craftphone
CRAFTPHONE_DB_PASSWORD=$password
CRAFTPHONE_INVITE_CODE=$invite
CRAFTPHONE_STUN_URLS=stun:$domain:3478
CRAFTPHONE_TURN_URLS=turn:$domain:3478?transport=udp,turn:$domain:3478?transport=tcp
CRAFTPHONE_TURN_SECRET=$turn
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
Description=PhoneOS account server
After=network-online.target postgresql.service
Wants=network-online.target
[Service]
User=craftphone
EnvironmentFile=$env
WorkingDirectory=$home
ExecStart=/usr/lib/jvm/java-21-openjdk-$(dpkg --print-architecture)/bin/java -XX:MaxRAMPercentage=50 -jar $home/craftphone-backend.jar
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

echo "== relay for calls"
# It must not become a way into this machine's or the provider's private network: only other callers can be reached through it.
(umask 077; cat > /etc/turnserver.conf <<X
listening-port=3478
listening-ip=$private
relay-ip=$private
$([ "$public" = "$private" ] || echo "external-ip=$public/$private")
min-port=49152
max-port=49999
realm=$domain
use-auth-secret
static-auth-secret=$turn
fingerprint
stale-nonce=600
user-quota=24
total-quota=600
no-tls
no-dtls
no-cli
no-tcp-relay
no-multicast-peers
allowed-peer-ip=$private
$(printf 'denied-peer-ip=%s\n' 0.0.0.0-0.255.255.255 10.0.0.0-10.255.255.255 100.64.0.0-100.127.255.255 127.0.0.0-127.255.255.255 \
  169.254.0.0-169.254.255.255 172.16.0.0-172.31.255.255 192.0.0.0-192.0.0.255 192.168.0.0-192.168.255.255 198.18.0.0-198.19.255.255 \
  240.0.0.0-255.255.255.255 ::1 fc00::-fdff:ffff:ffff:ffff:ffff:ffff:ffff:ffff fe80::-febf:ffff:ffff:ffff:ffff:ffff:ffff:ffff)
X
)
chown root:turnserver /etc/turnserver.conf; chmod 640 /etc/turnserver.conf
systemctl enable -q coturn
systemctl restart coturn

echo "== firewall and https"
mkdir -p /run/sshd # sshd -T needs it, and it is missing until the first login
ports=$(sshd -T | awk '$1 == "port" {print $2}')
[ -n "$ports" ] || { echo "can't tell the SSH port: not switching the firewall on, you would be locked out"; exit 1; }
open=(80/tcp 443/tcp 443/udp 3478/tcp 3478/udp 49152:49999/udp)
for p in $ports; do open+=("$p/tcp"); done
for p in "${open[@]}"; do
  if [ -n "$oracle" ]; then
    rule=(INPUT -p "${p#*/}" --dport "${p%/*}" -j ACCEPT)
    iptables -C "${rule[@]}" 2>/dev/null || iptables -I "${rule[@]}" # before the rule that refuses the rest
  else ufw allow "$p" >/dev/null; fi
done
if [ -n "$oracle" ]; then netfilter-persistent save; else ufw --force enable; fi
# Caddy gets the certificate, and replaces the X-Forwarded-For header that a visitor sends: the login limits count by it.
printf '%s {\n\treverse_proxy 127.0.0.1:8080\n}\n' "$domain" > /etc/caddy/Caddyfile
systemctl enable -q caddy
systemctl restart caddy || { echo "THE HTTPS SERVER DID NOT START. Another program on ports 80 or 443?"; ss -Htanp '( sport = :80 or sport = :443 )'; journalctl -u caddy -n 20 --no-pager; exit 1; }

up() { for _ in $(seq "$2"); do curl -fsS -m 5 "$1" 2>/dev/null | grep -q '"UP"' && return; sleep 2; done; return 1; }
up http://127.0.0.1:8080/actuator/health/readiness 60 || { echo "THE SERVER DID NOT START:"; journalctl -u craftphone -n 40 --no-pager; exit 1; }
up "https://$domain/actuator/health" 45 || { echo "The server runs, but https://$domain does not answer. Are ports 80 and 443 open in the provider's own firewall (at Oracle: the subnet's security list)? Then: journalctl -u caddy -n 40"; exit 1; }
systemctl is-active -q coturn || { echo "The relay for calls did not start: journalctl -u coturn -n 40"; exit 1; }
echo "READY: https://$domain ($([ -n "$invite" ] && echo "with invite code" || echo "open to everybody"))"
