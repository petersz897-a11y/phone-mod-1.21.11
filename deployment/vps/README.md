# A public account server on a VPS

One server for everybody: friends, chat, calls, and players who see the phone in each other's hand on any Minecraft server.

**Not run on a real VPS yet.** The release workflow on GitHub runs this script on a fresh Ubuntu 24.04; until that has passed once, expect surprises.

## Free: Oracle Cloud "Always Free"
Oracle is the only big provider we found whose small servers stay free without an end date. It asks for a card and a phone number to prove who
you are, so only you can make the account. Choose the home region near your players: it can't be changed. The Arm machines are often sold
out; the small AMD one is enough for a group of friends. Oracle may take back free machines that do nothing for a week.

1. Make an account at <https://www.oracle.com/cloud/free/> and stay on the free plan.
2. **Networking > Virtual cloud networks > Start VCN Wizard > "VCN with Internet Connectivity"**. Then in its public subnet open the
   **default security list > Add ingress rules**, each with source `0.0.0.0/0`:

   | Protocol | Destination ports |
   |---|---|
   | TCP | `80,443,3478` |
   | UDP | `443,3478,49152-49999` |
3. **Compute > Instances > Create instance**:
   - Image: **Canonical Ubuntu 24.04** (not "Minimal").
   - Shape: `VM.Standard.A1.Flex` with 1 OCPU and 6 GB, or `VM.Standard.E2.1.Micro` if that one is sold out. Both say "Always Free-eligible".
   - Network: the public subnet from step 2, with a public IPv4 address. Save the SSH key it offers.
   - **Advanced options > Management > Paste cloud-init script**: this installs everything by itself, so you never have to log in:
     ```bash
     #!/bin/bash
     cd /root
     for f in setup.sh craftphone-backend.jar; do curl -fLO --retry 9 --retry-all-errors https://github.com/petersz897-a11y/phoneOS/releases/latest/download/$f; done
     bash setup.sh auto MY-INVITE-CODE
     ```
     Change `MY-INVITE-CODE`, or leave it out to let everybody make an account.
4. After about ten minutes, open `https://1-2-3-4.sslip.io/actuator/health` in a browser, with your machine's public address and `-` for every
   dot. `{"status":"UP"}` means that it works. That address without `/actuator/health` goes into the phone: Settings > Account server.

No answer? Look at `sudo cat /var/log/cloud-init-output.log` on the machine. A name of your own is better than sslip.io in the long run: it stays the
same when you move to another machine.

## Any other VPS
You need Ubuntu 24.04, 1 GB of memory (2 GB is better), a public IPv4 address, and `setup.sh` and `craftphone-backend.jar` from the
[release](https://github.com/petersz897-a11y/phoneOS/releases).

1. With your own domain: make an **A record**, for example `phone.example.com`, with the VPS's IP address. Without one, write `auto` instead of the domain below.
2. Copy both files to the VPS and run the script:
   ```powershell
   scp craftphone-backend.jar setup.sh root@VPS-ADDRESS:/root/
   ssh root@VPS-ADDRESS bash /root/setup.sh phone.example.com
   ```
   It ends with `READY: https://phone.example.com`. With a code after the domain, only people who know it can create an account.
3. On the phone: Settings > Account server > `https://phone.example.com`, then Account > Create an account.

To update, copy the newer jar and run the script again. It makes a backup first and keeps accounts, password and invite code.

With Docker instead: `deployment/docker-compose.yml`, see the first lines there.

## What it sets up
PostgreSQL and the account server as a systemd service (both reachable only from the VPS itself), Caddy for https with a Let's Encrypt
certificate, coturn for calls between players whose networks allow no direct connection, a firewall that leaves only SSH and these ports
open, 2 GB of swap on small machines, and a backup every day in `/var/backups/craftphone`, kept for 14 days. The backups are on the same VPS and not encrypted: copy them away.

| Look at | Command on the VPS |
|---|---|
| the server's log | `journalctl -u craftphone -n 50` |
| the certificate | `journalctl -u caddy -n 50` |
| the relay for calls | `journalctl -u coturn -n 50` |
| restore a backup | `systemctl stop craftphone`, `runuser -u postgres -- pg_restore --clean --if-exists -d craftphone < FILE`, `systemctl start craftphone` |

## Seeing each other's phone
Both players need the mod, an account on the **same** account server, and a linked Minecraft account. Nothing has to be installed on the
Minecraft server. The phone appears and disappears within a few seconds. It doesn't work on servers that give players other ids than
Mojang's (offline mode). Settings > Privacy > "Others see the phone in my hand" switches it off.

## Before you tell strangers about it
You then store other people's data: names, who writes to whom and when, IP addresses in memory. You need a privacy policy and terms, and somebody who reads
the `reports` table. There is no password reset yet. See "Known gaps" in [SECURITY.md](../../SECURITY.md).
