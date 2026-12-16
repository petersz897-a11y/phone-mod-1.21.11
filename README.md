# CraftPhone OS

A smartphone operating system inside Minecraft Java Edition **1.21.11** (Fabric, Java 21), with its own account backend for friends, messaging and gifts.

In game: **H** takes the phone out (or puts it away), **right-click** or **G** opens it, **M** opens it straight from your pocket, **Esc** closes. The pause menu also has a **Phone** button. Rebind under Options > Controls > CraftPhone.

Friends work across servers: open **Discover** to find people by CraftPhone name or linked Minecraft name. Installing the same jar on a server is optional and adds a craftable `craftphone:phone` item and lets players see each other's phones.

| Folder | What it is |
|---|---|
| `client-mod/` | The Fabric mod: phone OS, 23 apps including voice calls, themes, notifications, backend client |
| `backend/` | Spring Boot 4.2 service: accounts, friends, messages, gifts, presence, WebSocket events |
| `shared-contracts/` | `openapi.yaml` (REST) and `websocket-events.md` |
| `deployment/` | Docker Compose (backend + PostgreSQL 17), env template, backup script |
| `dist/` | Built jars (not in git) |

Start with [DEPLOYMENT.md](DEPLOYMENT.md) to install, [FEATURE_STATUS.md](FEATURE_STATUS.md) for what works today, and [KNOWN_ISSUES.md](KNOWN_ISSUES.md) for limits.

## Quick start
1. Copy `dist/CraftPhone-0.1.0-1.21.11.jar` and [Fabric API](https://modrinth.com/mod/fabric-api) for 1.21.11 into `.minecraft/mods`, launch with Fabric Loader 0.17+.
2. Local apps (notes, calculator, clock, calendar, to-do, weather, browser launcher, waypoints, servers, gallery, settings) work with no server.
3. For friends, chat and calls, run a backend (`java -jar dist/craftphone-backend.jar`, port 8080) and set its address in Settings > Account server.
