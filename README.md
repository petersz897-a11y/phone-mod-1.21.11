# phoneOS (CraftPhone OS)

A smartphone operating system inside Minecraft Java Edition (Fabric), with its own account backend for friends, encrypted messages, voice and video calls, and gifts.

**Download:** the [releases](https://github.com/petersz897-a11y/phoneOS/releases) have one file per Minecraft version. Take the one for exactly your version; a version without a release has not passed its tests yet.

In game: **H** takes the phone out (or puts it away), **right-click** or **G** opens it, **M** opens it straight from your pocket, **Esc** closes. You can walk while it is open; drag the mouse beside the phone to look around. The pause menu also has a **Phone** button. In a call **N** mutes, **B** switches the camera and holding **J** hangs up. **F9** starts and stops a recording. Rebind under Options > Controls > CraftPhone. With Simple Voice Chat installed the defaults are **K** (open), **U** (take out) and **Y** (mute), because it uses M, H and N itself.

Friends work across servers: open **Discover** to find people by CraftPhone name or linked Minecraft name. Installing the same jar on a server is optional and adds a craftable `craftphone:phone` item and lets players see each other's phones.

| Folder | What it is |
|---|---|
| `client-mod/` | The Fabric mod: phone OS, 25 apps including voice and video calls, Recording Studio and a web browser |
| `backend/` | Spring Boot 4.2 service: accounts, friends, messages, gifts, presence, WebSocket events |
| `server-plugin/` | Paper plugin: text messages between a Minecraft server's players and phones. Setup: `deployment/relay/README.md` |
| `shared-contracts/` | `openapi.yaml` (REST) and `websocket-events.md` |
| `deployment/` | Docker Compose (backend, PostgreSQL 17, Redis), env template, backup script |
| `reports/` | One report per feature: design, tests, measurements, limits. Start with `final-report.md` |
| `dist/` | Built jars (not in git) |

To build for another Minecraft version: `cd client-mod; .\gradlew.bat remapJar "-Pmc=1.20.1"`, with any version in `client-mod/versions`. Without `-Pmc` it is 1.21.11. For 26.1 and newer, run `.\gradlew.bat mojangSource` first (it translates the source to the names those versions use), then build with Java 25.

Start with [DEPLOYMENT.md](DEPLOYMENT.md) to install, [FEATURE_STATUS.md](FEATURE_STATUS.md) for what works today, and [KNOWN_ISSUES.md](KNOWN_ISSUES.md) for limits.

## Quick start
1. Copy the [release](https://github.com/petersz897-a11y/phoneOS/releases) for your Minecraft version and [Fabric API](https://modrinth.com/mod/fabric-api) for the same version into `.minecraft/mods`, launch with Fabric Loader 0.17+.
2. Local apps (notes, calculator, clock, calendar, to-do, weather, browser, waypoints, servers, gallery, settings) work with no server.
3. Optional: FFmpeg for the Recording Studio, Simple Voice Chat for calls inside its groups. See [DEPLOYMENT.md](DEPLOYMENT.md).
4. For friends, chat and calls, run a backend (`java -jar dist/craftphone-backend.jar`, port 8080) and set its address in Settings > Account server.
