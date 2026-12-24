# Testing

All commands run from `client-mod` or `backend` on Windows. Scripts ending in `.sh` need Git Bash.

| Suite | Command | Result (2026-12-24, version 0.5.0) |
|---|---|---|
| Mod unit tests | `cd client-mod; .\gradlew.bat test` | 219 run, 0 failed, 4 skipped |
| Backend tests, on H2, on real PostgreSQL 17 (embedded) and with three backends sharing one Redis stand-in | `cd backend; .\gradlew.bat test` | 50 run, 0 failed |
| Full game test: real Minecraft window, with the browser checks | `cd client-mod; .\gradlew.bat runClientGameTest -PbrowserTest` | passed: 397 checks |
| The packaged jar, loaded as a normal launcher does (production Minecraft, no development files) | `.\gradlew.bat prodClientGameTest` | passed: 319 checks |
| Two Minecraft clients, backend killed with `kill -9` during a call | `./restart-test.sh <empty dir> -PskipVideo -PgametestOnly=live` | passed: 155 checks in the first client, 44 in the second; sound back 1.1 s after reconnecting |
| Two clients with Simple Voice Chat, LAN and dedicated server | the same with `-PwithSvc` | passed: 211 and 62 checks, 52 of them about Simple Voice Chat |
| Two clients with video calls through a recorder; then a search for message texts, sound and keys in everything the server saw | `./e2ee-test.sh <empty dir> -PnoWebcam` | passed: 193 and 59 checks; nothing readable found in the search |
| The same on a slow, stalling network (150 ms delay, 40 ms jitter, 0.7 s stall every 8 s, each way) | `E2EE_NETWORK=150,40,700 ./e2ee-test.sh <empty dir> -PskipVideo -PgametestOnly=live` | passed: 164 and 43 checks |

The restart test without Simple Voice Chat and the bad-network test ran on `cc861bf`, just before the last recording fixes (encoder
threads, block length) and the arm position; the backend tests too, and the backend has not changed since. Everything else ran on `0ef63ea`,
the final code.

Before the `.sh` tests, build the backend once: `cd backend; .\gradlew.bat bootJar`.

Four mod unit tests are skipped on purpose and shown as skipped: `RealCameraTest` opens real webcams
(`CRAFTPHONE_REAL_CAMERA=1`), and the three in `AecBenchTest` need speech recordings that are not in the repository.

## Options of the game test

| Option | Effect |
|---|---|
| `-PtestBackend=http://localhost:18080` | also runs the live part against a running backend, with a second Minecraft client |
| `-PgametestOnly=live`, `model`, `browser`, `recording` or `"phone view"` | runs only that part |
| `-PbrowserTest` | includes the browser checks (downloads Chromium, 171 MB, once) |
| `-PwithSvc` | loads Simple Voice Chat in both clients |
| `-PskipVideo` / `-PnoWebcam` | no video calls / video calls with a generated picture only |

The test window must not be minimised. Run the full test and the packaged jar test one at a time and with nothing else playing sound:
they measure what the sound device plays. The live part uses a test tone instead of the microphone. Results:
`client-mod/build/run/clientGameTest/craftphone-gametest.txt`, screenshots in `screenshots/` beside it.

## What is covered

- **Phone:** lock screen, PIN, every app opens, app switcher, themes, all default keys free of clashes (also with Simple Voice
  Chat), taking the phone out and away, hotbar items stay usable, third person, chat, Nether, death and respawn.
- **Live screen and model:** the held phone shows the real interface, privacy in third person, frame cost, phone in view at several
  window shapes.
- **Home screen:** 5 window sizes with 3 GUI scales each, drag and drop, folders, dock, pages, saved layout.
- **Notes:** the acceptance script with real keyboard and mouse, draft recovery. Saving while the game quits (`JsonStoreTest`).
- **Browser:** pages, typing, emoji, scrolling, downloads, private tabs, YouTube, crash of a page and of the whole browser, process
  isolation, nothing left running.
- **Recording Studio:** 4K60 and 1080p files checked with ffprobe, picture and sound in step, pause, FFmpeg killed, library, game
  sound without other programs' sound.
- **Two players:** register, find, befriend, chat, call, mute, push-to-talk with the phone open and closed, game sounds lowered,
  call recording with decline, allow and withdraw (and the other voice really is in the file), gifts, encryption and safety number,
  video 1:1 and in a group of three, LAN.
- **Backend:** accounts, chat rules, gifts, calls, privacy, discovery, Minecraft link against a fake Mojang server, encryption, upgrade of an
  old database, rate limits, presence and calls across replicas, Redis failing, cleanup of empty conversations.

## Not tested

- Real webcams (the one that could be opened gave only black pictures), echo removal on real speakers, a person talking on both ends.
- Docker Compose and a real Redis (Docker is not installed on the build machine; the tests use a Redis stand-in).
- Minecraft linking with real Microsoft accounts; two physical computers; TURN; video on a bad network.
- macOS and Linux; the Low integrity protection of the browser exists only on Windows.
- Other mods than Simple Voice Chat (Sodium, shaders and so on); vanilla players on a companion server.
- A third person joining while a call is recorded; recording consent in a video call.
- Weaker PCs; every speed number comes from a Ryzen 9 9950X3D with an RTX 4080 SUPER.
