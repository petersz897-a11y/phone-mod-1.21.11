# <img src="client-mod/src/main/resources/assets/craftphone/icon_64.png" width="40" alt=""> PhoneOS

A smartphone operating system inside Minecraft Java Edition (Fabric), with its own account backend for friends, encrypted messages, voice and video calls, and gifts.

**Download:** the [latest release](https://github.com/petersz897-a11y/phoneOS/releases/latest) has a file for each Minecraft version from 1.19 to 1.21.11. Take the one that ends in exactly your version. Until 0.7.4 the mod was called CraftPhone OS; inside, its id still is `craftphone`.

In game: **H** takes the phone out (or puts it away), **right-click** or **G** opens it, **M** opens it straight from your pocket, **Esc** closes. You can walk while it is open; right-click a video, the camera or beside the phone (or press the button with the eye) to look around with the mouse, and again to get the pointer back. While you move, the phone is down in the corner. The **Camera** app takes photos and videos of what is in front of you, without the hotbar, and selfies. The **App Store** has games to download and cases for the phone. The pause menu also has a **Phone** button. In a call **N** mutes, **B** switches the camera and holding **J** hangs up. **F9** starts and stops a recording. Rebind under Options > Controls > PhoneOS. With Simple Voice Chat installed the defaults are **K** (open), **U** (take out) and **Y** (mute), because it uses M, H and N itself.

Friends work across servers: open **Discover** to find people by PhoneOS name or linked Minecraft name. Installing the same jar on a server is optional and adds a craftable `craftphone:phone` item and lets players see each other's phones.

| Folder | What it is |
|---|---|
| `client-mod/` | The Fabric mod: phone OS, 28 apps including games and an App Store, voice and video calls, Recording Studio and a web browser |
| `store/` | The App Store's games. `python store/build.py` builds them from `store/src`; what is on the main branch is what phones can download |
| `backend/` | Spring Boot 4.2 service: accounts, friends, messages, gifts, presence, WebSocket events |
| `server-plugin/` | Paper plugin: text messages between a Minecraft server's players and phones. Setup: `deployment/relay/README.md` |
| `shared-contracts/` | `openapi.yaml` (REST) and `websocket-events.md` |
| `deployment/` | [Public server on a VPS](deployment/vps/README.md) (also a free one), Docker Compose, release notes |
| `reports/` | One report per feature: design, tests, measurements, limits. Start with `final-report.md` |
| `dist/` | Built jars (not in git) |

To build for another Minecraft version: `cd client-mod; .\gradlew.bat remapJar "-Pmc=1.20.1"`, with any version in `client-mod/versions`. Without `-Pmc` it is 1.21.11. The files for 26.1 and newer are unfinished and have no release.

Start with [DEPLOYMENT.md](DEPLOYMENT.md) to install, [FEATURE_STATUS.md](FEATURE_STATUS.md) for what works today, and [KNOWN_ISSUES.md](KNOWN_ISSUES.md) for limits.

## Quick start
1. Copy the [release](https://github.com/petersz897-a11y/phoneOS/releases) for your Minecraft version and [Fabric API](https://modrinth.com/mod/fabric-api) for the same version into `.minecraft/mods`, launch with Fabric Loader 0.17+.
2. Local apps (notes, calculator, clock, calendar, to-do, weather, browser, waypoints, servers, gallery, settings) work with no server.
3. Optional: FFmpeg for the Recording Studio and the Camera's videos (photos work without), Simple Voice Chat for calls inside its groups. See [DEPLOYMENT.md](DEPLOYMENT.md).
4. For friends, chat and calls, you need a backend. On your own computer the phone starts it by itself, see [DEPLOYMENT.md](DEPLOYMENT.md); for another server set its address in Settings > Account server.
