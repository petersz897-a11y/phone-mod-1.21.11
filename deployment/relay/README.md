# Text messages between SoKunSMP and players on other servers

```
players on SoKunSMP <-> plugin on SoKunSMP <-> your relay <-> CraftPhone mod on the other player's PC
     /phone msg                       HTTPS out        HTTPS out          (whatever server they play on)
```

A player types `/phone msg Alex hello`. Alex, on any server or in singleplayer, sees `[Steve@SoKunSMP] hello` on the phone and
answers. Nothing is sent through the other Minecraft server, so its owner installs and changes nothing.

| You need | Where |
|---|---|
| `craftphone-backend.jar` (the relay), Java 21, Caddy | your PC or a small rented server (VPS) |
| `CraftPhoneServer-0.7.0.jar` (the plugin) | SoKunSMP, Paper 1.21.11 |
| `CraftPhone-0.7.0-1.21.11.jar` and Fabric API | every person who wants to be reachable outside SoKunSMP |
| a domain name, or a free dynamic DNS name | points to the relay |

Caddy is a general web server that adds HTTPS. It is the one part that is not written here; it can't read the messages.

## Home PC or VPS
On your home PC, messages only move while the PC is on, and everybody who connects learns your home IP address. Some
providers give no public IPv4 address (compare the WAN address in your router with the one a "what is my IP" site shows; if they
differ, a port forward can't work). In those cases use a small VPS: the steps are the same, without the router.

## 1. Start the relay
1. Make a folder, for example `C:\relay`. Copy `craftphone-backend.jar` into it, and `application.yml.example` as `application.yml`.
2. Make a secret in PowerShell and put it in `application.yml` under `secret`. Choose an invite code too.
   ```powershell
   "{0:N}{1:N}" -f [guid]::NewGuid(), [guid]::NewGuid()
   ```
3. Start it from that folder and leave the window open. It should say `Added the server account SoKunSMP`.
   ```powershell
   java -jar craftphone-backend.jar
   ```

`application.yml` holds the secret: don't send it to anyone or put it in a public repository.

## 2. Make it reachable
1. Point your domain name (an A record) to your public IP address. With a changing address, use a dynamic DNS name.
2. Router: forward TCP **80** and **443** to this PC. **Do not open 8080.** Allow the same two ports in the Windows firewall
   (PowerShell as administrator):
   ```powershell
   New-NetFirewallRule -DisplayName "CraftPhone relay (Caddy)" -Direction Inbound -Protocol TCP -LocalPort 80,443 -Action Allow
   ```
3. Get Caddy from caddyserver.com, copy `Caddyfile.example` as `Caddyfile`, put your domain in it, and start it in that folder:
   ```powershell
   caddy run
   ```
4. From a phone on mobile data, open `https://YOUR-DOMAIN/actuator/health`. It must say `UP`.

## 3. Connect SoKunSMP
1. Put `CraftPhoneServer-0.7.0.jar` into `plugins` and start the server once.
2. Edit `plugins/CraftPhone/config.yml`: `url: https://YOUR-DOMAIN`, `name: SoKunSMP`, and the same secret as in step 1.
3. Restart. The log must say `Connected to the relay as SoKunSMP`. The plugin only connects outwards: SoKunSMP needs no new port.

The plugin's folder holds the secret, the encryption key and waiting messages. Treat it like a password file; don't share backups of it.

## 4. Add a person
1. They install the mod and Fabric API, open the phone and go to Settings > Account server: `https://YOUR-DOMAIN`.
2. Account > Create account, with your invite code.
3. You, on SoKunSMP: `/phone add TheirName`. They accept in the Friends app. (Or they ask first, and the same command accepts.)

Nobody can be written to before they accept. They can remove or block the server, or mute one of its players.

## Commands on SoKunSMP
| Command | Does |
|---|---|
| `/phone msg <contact> <text>` | writes to a contact |
| `/phone r <text>` | answers the last one who wrote to you |
| `/phone contacts`, `/phone status` | who can be reached; what is still waiting |
| `/phone block <contact>`, `/phone unblock <contact>` | stops one contact from writing to you |
| `/phone add <name>`, `/phone remove <name>` | the server's contacts (operators, `craftphone.admin`) |

`craftphone.use` lets a player write; everyone has it until you take it away with your permissions plugin. A mute in your chat plugin does
not cover `/phone`, so take this permission from muted players.

On the phone, an answer goes to the player who wrote. When several did, use Reply on a message or start with `@Steve`. An answer that
could be meant for two players is never delivered on a guess.

## What happens when something is off
| Off | Then |
|---|---|
| the other person's game | the relay keeps the message; they get it at the next start |
| SoKunSMP, or the player there | kept on the relay, then in the plugin until the player joins; the sender is told |
| the relay or the internet | the plugin keeps messages in its folder and tries again for 72 hours, then tells the player it failed |

`Delivered to Alex` appears in the chat when the message is on Alex's PC, not when it was read. On the phone, "delivered" means the plugin has
it. After a crash at the wrong moment a player may see one message twice; it isn't lost.

`logs/relay.log` has a line for each message: `stored`, `delivered` or `refused`, with names and numbers, never the text.
Limits: 10 messages a minute per player, 20 a minute per phone, 256 characters; change them in `config.yml`.

## Who can read what
Messages are encrypted from the plugin to the phone. The relay sees who writes to whom and when, not the text, and keeps
the encrypted messages in its database. **SoKunSMP itself can read
them**, because it shows them to its players; the phone says so in the chat. Tell your players. Paper also writes every typed command,
including `/phone msg`, to its own log unless you set `commands.log: false` in `spigot.yml`.

## Rules of other servers
- Nothing joins the other server or writes in its chat, so there is no bot that could be banned there. That is why it works this way: a bot
  account that joins and uses `/msg` breaks the rules of many servers and gets banned as spam. Do that only with the owner's written OK.
- The other player does run a client mod. Some servers forbid client mods or allow only certain ones, so they must check
  their server's rules first.
- Only add people who asked for it. Don't use this to advertise SoKunSMP on other servers; many ban for that.
- You store who writes to whom about real people, maybe children. Tell them, and delete accounts and the `data` folder when you stop.

## Backup, updates, a leaked secret
- Backup: stop the relay, copy the `data` folder. Update: stop, back up, replace the jar, start.
- Automatic start with Windows isn't set up: after a restart of the PC, start the relay and Caddy again (steps 1.3 and 2.3).
- Leaked secret: put a new one in `application.yml` and `config.yml` and restart both. The old one stops working at once.
- Remove a server: take it off the list under `peers` and restart the relay.

## Test plan
Do these in order; write down what you see. A is a player on SoKunSMP, B has the mod and plays on another server.

| # | Do | Expect |
|---|---|---|
| 1 | Open `https://YOUR-DOMAIN/actuator/health` from outside your home | `UP` |
| 2 | Start SoKunSMP | log: `Connected to the relay as SoKunSMP` |
| 3 | `/phone add B`, B accepts | operators see that B is a contact; `/phone contacts` lists B |
| 4 | A: `/phone msg B hello` | B, on the other server, sees `[A@SoKunSMP] hello`; A sees `Delivered to B` |
| 5 | B answers on the phone | A sees it in chat; under B's message it says "delivered" |
| 6 | B quits the game, A writes twice, B starts again | both arrive in order; only then `Delivered to B` |
| 7 | A leaves, B writes, A joins | B is told that A is away; A gets it on joining |
| 8 | Stop the relay, A writes, start the relay | A is told it was saved; it arrives once |
| 9 | A sends 11 messages in a minute | the 11th is refused with a reason |
| 10 | A second player C writes to B, B answers without Reply or a name | B is asked who it is for; neither A nor C gets it |
| 11 | A: `/phone block B`, B writes to A | B is told it could not be delivered |
| 12 | Put a wrong secret in `config.yml` | log: `Wrong username or password`; nothing is sent |
| 13 | Search `logs/relay.log` for a word from a message | not found |

Automatic tests cover the same cases on one PC, but not your domain, router or other plugins:
- without a Minecraft server: `cd backend; .\gradlew.bat bootJar`, then `cd ..\server-plugin; .\gradlew.bat test`
- steps 2 to 5, 7 and 9 on a real Paper server with a real client: `client-mod/paper-test.sh` (Git Bash)

## Voice, later
Not built, and text doesn't wait for it. Two separate jobs:
1. **Phone to phone:** exists already. CraftPhone users can call each other through this same relay, whatever server they play on.
2. **Talking from SoKunSMP without the mod:** the plugin would have to join Simple Voice Chat (UDP 24454 open on SoKunSMP), turn its sound
   into CraftPhone calls and encrypt it as a call member. That needs call support in the plugin, sound mixing per player and tests with
   real microphones. It is larger than the text part, and people without the mod or Simple Voice Chat still couldn't take part.
