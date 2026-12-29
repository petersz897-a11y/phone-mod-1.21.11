# Installing and deploying

## The mod (players)
1. Install Fabric Loader (0.17 or newer) for your Minecraft version and Java 21 (17 is enough up to Minecraft 1.20.4).
2. Put `PhoneOS-<version>+<your Minecraft version>.jar` from the [latest release](https://github.com/petersz897-a11y/phoneOS/releases/latest) and Fabric API for the same Minecraft version in `.minecraft/mods`. Delete an older `CraftPhone-….jar`.
3. Launch. Press **M** (**K** with Simple Voice Chat). The first unlock needs no PIN; set one in Settings > Lock & privacy.
4. For friends and chat: Settings > Account server, enter your server's address (e.g. `https://phone.example.com`), then Account > Create account.

The mod works on any server (it is client-only) and in singleplayer. It does not need the backend for local apps.

Everybody who writes to each other needs version 0.5.0 or newer: messages are end-to-end encrypted. Updating keeps accounts, settings and old messages.

### Optional extras
| For | You need |
|---|---|
| Recording Studio | FFmpeg: `winget install -e --id Gyan.FFmpeg`, then restart the game. It is not bundled, for licence reasons. |
| In-phone browser | Windows with Microsoft Edge (part of Windows) or Chrome; nothing to download. Without either, the phone offers to download Chromium once (171 MB, checked against a fixed checksum). |
| Calls inside Simple Voice Chat | Simple Voice Chat 2.6 for 1.21.11 on the server and on every player's PC, and the PhoneOS jar on the server too. |

### Paper servers
To let a Paper server's players write to people on other servers, see [deployment/relay/README.md](deployment/relay/README.md).

## The backend, quickest way (one computer, testing)
```powershell
java -jar dist\craftphone-backend.jar
```
Or put `deployment/start-server.bat` beside the jar and double-click it: that server is reachable from this computer only. Its address is `http://localhost:8080` (http, not https).

From 0.7.4 on you don't have to start it: when the jar is `phoneOS-server/craftphone-backend.jar` in your home folder (`C:\Users\you` on Windows) and the phone's account server is an address on this computer where nothing answers, the phone starts it with the game's own Java, or with `java` when the game runs on an older one than 21. It writes `server.log` in that folder and closes with the game; the jar has to be from 0.7.4 or newer for that.

Listens on port 8080 and keeps data in `.\data\craftphone.mv.db` (H2). Change the port with `$env:PORT = "9090"` before starting.

## The backend with PostgreSQL (Docker)
```powershell
cd deployment
copy .env.example .env
notepad .env
docker compose up -d --build
```
Set a long random `POSTGRES_PASSWORD` and `REDIS_PASSWORD` in `.env` (letters and digits only for Redis). Health check: `http://localhost:8080/actuator/health/readiness`; it is "UP" only when the database and Redis answer.

A second backend for more load or for updates without a break: `docker compose --profile replicas up -d --build` (port `BACKEND2_PORT`, 8081 by default). Both share calls, presence and rate limits through Redis; no sticky sessions are needed.

**Status: written but not run on the build machine (Docker isn't installed there).** The migrations are verified against PostgreSQL 17 by the backend test suite; Redis mode against a Java stand-in for Redis.

Without Docker, point the jar at any PostgreSQL 14+:
```powershell
$env:CRAFTPHONE_DB_URL = "jdbc:postgresql://localhost:5432/craftphone"
$env:CRAFTPHONE_DB_USER = "craftphone"
$env:CRAFTPHONE_DB_PASSWORD = "your-password"
$env:CRAFTPHONE_REDIS_URL = "redis://:password@localhost:6379"   # only for several backends
java -jar dist\craftphone-backend.jar
```

## Settings
| Variable | Meaning |
|---|---|
| `PORT` | Port, 8080 by default |
| `CRAFTPHONE_DB_URL`, `_USER`, `_PASSWORD` | PostgreSQL; unset means the H2 file |
| `CRAFTPHONE_REDIS_URL` | Shared state for several backends; unset means one backend with its state in memory, and calls end when it restarts. With Redis they go on. |
| `CRAFTPHONE_INVITE_CODE` | Code that new accounts need; unset means anybody can register |
| `CRAFTPHONE_VIDEO_MAX_PARTICIPANTS` | People in a video call, 4 by default |
| `CRAFTPHONE_STUN_URLS` | Google's and Cloudflare's public STUN servers by default. They see the players' IP addresses; set your own if you don't want that. |
| `CRAFTPHONE_TURN_URLS`, `CRAFTPHONE_TURN_SECRET` | Your own TURN server (coturn with `use-auth-secret`), for players whose networks don't allow direct video |

Updating: stop the old jar, back up the database, start the new jar. It upgrades the database by itself. Going back to an older version needs the backup.

## Going public
On a VPS with Ubuntu 24.04, one script does all of this: [deployment/vps/README.md](deployment/vps/README.md). By hand:

Put a TLS reverse proxy in front (it must pass WebSocket upgrades on `/ws` and `/voice`), e.g. Caddy:
```
phone.example.com {
    reverse_proxy localhost:8080
}
```
Back up with `deployment/backup.ps1` and store dumps encrypted. Read SECURITY.md "Known gaps" first. Do not deploy publicly without terms and a privacy policy.

## Building from source
```powershell
cd client-mod; .\gradlew.bat build dist     # mod jar -> dist\
cd ..\backend; .\gradlew.bat bootJar        # backend jar -> backend\build\libs\
cd ..\server-plugin; .\gradlew.bat jar      # Paper plugin -> server-plugin\build\libs\
```

## Optional server companion
Copy the same `PhoneOS-*.jar` and Fabric API into a Fabric 1.21.11 server's `mods` folder. Players then get a craftable `craftphone:phone` item (iron, glass pane, redstone, copper) and see who is holding a phone. Without it, everything else (friends, discovery, messages, notifications, calls) still works through the PhoneOS backend, on any server. Not checked yet: whether players without the mod can still join once the server registers the phone item (Fabric's registry sync may refuse them). Until that is tested, only add it to servers where everyone uses PhoneOS.

## Minecraft account linking
The backend asks Mojang's session server to confirm links (`CRAFTPHONE_MOJANG_SESSION_URL`, default `https://sessionserver.mojang.com`). The backend needs outbound HTTPS to it; nothing else about Minecraft accounts is stored besides the confirmed UUID and name.
