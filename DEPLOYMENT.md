# Installing and deploying

## The mod (players)
1. Install Fabric Loader (0.17 or newer) for Minecraft **1.21.11** and Java 21.
2. Put `dist/CraftPhone-0.1.0-1.21.11.jar` and Fabric API (1.21.11 build) in `.minecraft/mods`.
3. Launch. Press **P**. The first unlock needs no PIN; set one in Settings > Lock & privacy.
4. For friends and chat: Settings > Account server, enter your server's address (e.g. `https://phone.example.com`), then Account > Create account.

The mod works on any server (it is client-only) and in singleplayer. It does not need the backend for local apps.

## The backend, quickest way (one computer, testing)
```powershell
java -jar dist\craftphone-backend.jar
```
Listens on port 8080 and keeps data in `.\data\craftphone.mv.db` (H2). Change the port with `$env:PORT = "9090"` before starting.

## The backend with PostgreSQL (Docker)
```powershell
cd deployment
copy .env.example .env
notepad .env
docker compose up -d --build
```
Set a long random `POSTGRES_PASSWORD` in `.env`. Health check: `http://localhost:8080/actuator/health`.
**Status: written but not run on the build machine (Docker isn't installed there).** The migration itself is verified against PostgreSQL 17.12 by the backend test suite.

Without Docker, point the jar at any PostgreSQL 14+:
```powershell
$env:CRAFTPHONE_DB_URL = "jdbc:postgresql://localhost:5432/craftphone"
$env:CRAFTPHONE_DB_USER = "craftphone"
$env:CRAFTPHONE_DB_PASSWORD = "your-password"
java -jar dist\craftphone-backend.jar
```

## Going public
Put a TLS reverse proxy in front (it must pass WebSocket upgrades on `/ws`), e.g. Caddy:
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
```

## Optional server companion
Copy the same `CraftPhone-*.jar` and Fabric API into a Fabric 1.21.11 server's `mods` folder. Players then get a craftable `craftphone:phone` item (iron, glass pane, redstone, copper) and see who is holding a phone. Without it, everything else (friends, discovery, messages, notifications, calls) still works through the CraftPhone backend, on any server. Not checked yet: whether players without the mod can still join once the server registers the phone item (Fabric's registry sync may refuse them). Until that is tested, only add it to servers where everyone uses CraftPhone.

## Minecraft account linking
The backend asks Mojang's session server to confirm links (`CRAFTPHONE_MOJANG_SESSION_URL`, default `https://sessionserver.mojang.com`). The backend needs outbound HTTPS to it; nothing else about Minecraft accounts is stored besides the confirmed UUID and name.
