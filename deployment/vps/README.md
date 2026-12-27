# A public account server on a VPS

One server for everybody: friends, chat, calls, and players who see the phone in each other's hand on any Minecraft server.

**Not run on a real VPS yet.** The script is written for Ubuntu 24.04 and was only checked for its syntax and its arguments.

## You need
- A VPS with **Ubuntu 24.04**, 1 CPU, 2 GB of memory, 25 GB of disk and a public IPv4 address, near your players.
- A domain name. Use your own: its address goes into the mod, and it stays the same when you change to another VPS.
- `craftphone-backend.jar` from this version (`cd backend; .\gradlew.bat bootJar`, then `backend\build\libs\`).

## Set it up
1. At your domain provider, make an **A record**, for example `phone.example.com`, with the VPS's IP address.
2. Copy the jar and the script to the VPS and run the script:
   ```powershell
   scp craftphone-backend.jar deployment/vps/setup.sh root@VPS-ADDRESS:/root/
   ssh root@VPS-ADDRESS bash /root/setup.sh phone.example.com
   ```
   It ends with `READY: https://phone.example.com`. With a code after the domain, only people who know it can create an account.
3. On the phone: Settings > Account server > `https://phone.example.com`, then Account > Create an account, then **Link Minecraft account**.

To update, copy the newer jar and run the script again. It makes a backup first and keeps accounts, password and invite code.

## What it sets up
PostgreSQL and the account server (both reachable only from the VPS itself), Caddy for https, a firewall that leaves SSH, 80 and
443 open, and a backup every day in `/var/backups/craftphone`, kept for 14 days. The backups are on the same VPS and not encrypted: copy them away.

| Look at | Command on the VPS |
|---|---|
| the server's log | `journalctl -u craftphone -n 50` |
| the certificate | `journalctl -u caddy -n 50` |
| restore a backup | `systemctl stop craftphone`, `runuser -u postgres -- pg_restore --clean --if-exists -d craftphone < FILE`, `systemctl start craftphone` |

## Seeing each other's phone
Both players need the mod, an account on the **same** account server, and a linked Minecraft account. Nothing has to be installed on the
Minecraft server. The phone appears and disappears within a few seconds. It doesn't work on servers that give players other ids than
Mojang's (offline mode). Settings > Privacy > "Others see the phone in my hand" switches it off.

## Before you tell strangers about it
You then store other people's data: names, who writes to whom and when, IP addresses in memory. You need a privacy policy and terms, and somebody who reads
the `reports` table. There is no password reset yet. See "Known gaps" in [SECURITY.md](../../SECURITY.md).
