# Testing

| Suite | Command | Result (2026-12-16) |
|---|---|---|
| Client unit tests (calculator, PIN hashing, links, text input, notifications, jitter buffer, Opus round trip, noise gate, echo canceller in 7 simulated-room scenarios + FFT) | `cd client-mod; .\gradlew.bat test` | 21/21 pass |
| Client game test: real Minecraft 1.21.11 window, real keyboard input | `cd client-mod; .\gradlew.bat runClientGameTest` | 34/34 checks pass |
| Client game test + live backend (chat and a real call) | start backend on 18080, then `.\gradlew.bat runClientGameTest -PtestBackend=http://localhost:18080` | 51/51 checks pass |
| Backend two-user flow on H2 | `cd backend; .\gradlew.bat test` | 2/2 pass |
| Same flow on PostgreSQL 17.12 (embedded binaries, no Docker) | included in `.\gradlew.bat test` | 2/2 pass |
| Calls: ring/answer/audio relay/mute/hang up, decline/cancel/missed | included in `.\gradlew.bat test` | 2/2 pass |

## What the game test checks
Lock screen, Enter-to-unlock with animation, all 22 apps open and render without errors (screenshot each), app switcher and close-all, calculator typed with the real keyboard (12*(3+4) = 84), ESC goes back then closes, notes persisted to disk and found by search, wrong PIN rejected, right PIN accepted, PIN not in settings file, 3 themes, P opens the phone inside a singleplayer world, in-game toast while closed.
Live part: the phone registers on the backend and its WebSocket goes live; a second user (scripted HTTP client) sends a friend request (arrives live as a notification), the phone accepts, the friend messages (arrives live while the phone is closed), and a reply typed into the phone's Messages app reaches the friend.

Screenshots: `client-mod/build/run/clientGameTest/screenshots/`. Report: `client-mod/build/run/clientGameTest/craftphone-gametest.txt`.

Call part of the live test: the friend rings the Minecraft client, it answers with the Enter key, 50 Opus packets of a tone reach the phone and are decoded and mixed, the phone's audio (a generated tone in place of the microphone, at zero volume) reaches the friend and decodes to a clean signal, mute stops all audio, hang-up ends the call and releases the audio lines.

## What the backend test checks
Registration, case-insensitive unique usernames, wrong password, auth required, strangers can't chat, search, friend request and acceptance with live events, presence, one direct chat per pair, live message delivery, idempotent resend, ordering and catch-up, unread counts, third user can't read the chat, edit/delete permissions with live events, gift ownership and idempotency and daily cooldown, blocking stops messages and requests, refresh rotation and reuse detection, logout kills the token, error envelope and validation.

## Not tested yet
Real microphone capture and real speakers by a person; calls with 3+ people; calls over a lossy network; Two Minecraft clients at once; two physical computers; latency/packet-loss simulation; mod compatibility with other mods (Sodium etc.); UI scale and resolution matrix beyond the 854x480 test window; Docker Compose; sleep timeout; PIN lockout delay; gifts UI; group admin endpoints; session/password/account-deletion endpoints.
