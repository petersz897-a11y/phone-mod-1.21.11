# Testing

| Suite | Command | Result (2026-12-16) |
|---|---|---|
| Client unit tests (calculator, PIN hashing, links, text input, notifications, jitter buffer, Opus round trip, noise gate, echo canceller, phone hold states, held-screen painter, cosmetics) | `cd client-mod; .\gradlew.bat test` | 28/28 pass |
| Client game test: real Minecraft 1.21.11 window, real keyboard and mouse input, physical phone | `cd client-mod; .\gradlew.bat runClientGameTest` | all checks pass |
| Client game test + live backend + **second Minecraft client** (chat, call, discovery, friends, two servers, LAN with companion) | start backend on 18080, then `.\gradlew.bat runClientGameTest -PtestBackend=http://localhost:18080` | client A 102/102, client B 15/15 checks pass |
| Backend two-user flow on H2 | `cd backend; .\gradlew.bat test` | 2/2 pass |
| Same flow on PostgreSQL 17.12 (embedded binaries, no Docker) | included in `.\gradlew.bat test` | 2/2 pass |
| Calls: ring/answer/audio relay/mute/hang up, decline/cancel/missed | included in `.\gradlew.bat test` | 2/2 pass |
| Discovery and privacy; Minecraft link against a fake Mojang session server; nearby with mutual sightings | included in `.\gradlew.bat test` | 2/2 pass |
| End-to-end encryption, two clients through a recorder (`-PgametestOnly=live` skips the offline checks, `-PnoWebcam` uses a generated picture) | `cd backend; .\gradlew.bat bootJar`, then in Git Bash `cd client-mod; ./e2ee-test.sh <empty dir> -PnoWebcam` | all checks pass (2026-12-23) |

## What the game test checks
Lock screen, Enter-to-unlock with animation, all 22 apps open and render without errors (screenshot each), app switcher and close-all, calculator typed with the real keyboard (12*(3+4) = 84), ESC goes back then closes, notes persisted to disk and found by search, wrong PIN rejected, right PIN accepted, PIN not in settings file, 3 themes, P opens the phone inside a singleplayer world, in-game toast while closed.
Live part: the phone registers on the backend and its WebSocket goes live; a second user (scripted HTTP client) sends a friend request (arrives live as a notification), the phone accepts, the friend messages (arrives live while the phone is closed), and a reply typed into the phone's Messages app reaches the friend.

Screenshots: `client-mod/build/run/clientGameTest/screenshots/`. Report: `client-mod/build/run/clientGameTest/craftphone-gametest.txt`.

Call part of the live test: the friend rings the Minecraft client, it answers with the Enter key, 50 Opus packets of a tone reach the phone and are decoded and mixed, the phone's audio (a generated tone in place of the microphone, at zero volume) reaches the friend and decodes to a clean signal, mute stops all audio, hang-up ends the call and releases the audio lines.

## Physical phone (game test)
H takes the phone out (animation state checked mid-way, screenshot), it is held with the screen on and the open prompt showing; typing h/g/p in chat does nothing; right-click starts the opening animation and opens the phone; a second click doesn't stack anything; Esc runs the closing animation back into the hand and Minecraft has the mouse again; G opens, Left Alt returns to gameplay; third person front and back screenshots; cosmetics screenshot; H puts it away; M opens from the pocket and it goes back after closing; the pause-menu Phone button opens it; switching hotbar slot puts it away; holding the companion's `craftphone:phone` item takes it out and right-click opens it, dropping the item puts it away; teleporting to the Nether puts it away; dying stores it at once and nothing is stuck after respawning.

## Two Minecraft clients (live)
Client A launches a second real client (B, own game folder, own account) and both register through their own game. A plays in a world whose server runs the companion; B in its own world whose server doesn't (two different servers). A finds B in Discover by username and by display name, sees B online and "in Minecraft" but not B's server (not friends yet), taps **Add friend** on B's profile with the mouse; B gets the notification and taps **Accept**; A is notified; as friends A now sees B's server. A types a message, B is notified and types a reply, A receives it. A calls B, B answers on its call screen, A hangs up. A sets Busy. A opens its world to LAN; B joins it (companion present now), sees A as Busy and in Minecraft, and takes its phone out; A's client learns through the companion that B holds a phone and a screenshot shows B holding it.

## What the backend test checks
Registration, case-insensitive unique usernames, wrong password, auth required, strangers can't chat, search, friend request and acceptance with live events, presence, one direct chat per pair, live message delivery, idempotent resend, ordering and catch-up, unread counts, third user can't read the chat, edit/delete permissions with live events, gift ownership and idempotency and daily cooldown, blocking stops messages and requests, refresh rotation and reuse detection, logout kills the token, error envelope and validation.

## Not tested yet
Real microphone capture and real speakers by a person; calls with 3+ people; calls over a lossy network; two physical computers; Minecraft linking and the linked-account phone visibility with real Microsoft accounts; the companion on a dedicated server; vanilla clients joining a companion server; latency/packet-loss simulation; mod compatibility with other mods (Sodium etc.); UI scale and resolution matrix beyond the 854x480 test window; Docker Compose; sleep timeout; PIN lockout delay; gifts UI; group admin endpoints; session/password/account-deletion endpoints.
