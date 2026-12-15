# Testing

| Suite | Command | Result (2026-12-16) |
|---|---|---|
| Client unit tests (calculator parser, PIN hashing, link resolution, text input, notifications) | `cd client-mod; .\gradlew.bat test` | 7/7 pass |
| Client game test: real Minecraft 1.21.11 window, real keyboard input | `cd client-mod; .\gradlew.bat runClientGameTest` | 34/34 checks pass |
| Client game test + live backend | start backend on 18080, then `.\gradlew.bat runClientGameTest -PtestBackend=http://localhost:18080` | 40/40 checks pass |
| Backend two-user flow on H2 | `cd backend; .\gradlew.bat test` | 2/2 pass |
| Same flow on PostgreSQL 17.12 (embedded binaries, no Docker) | included in `.\gradlew.bat test` | 2/2 pass |

## What the game test checks
Lock screen, Enter-to-unlock with animation, all 22 apps open and render without errors (screenshot each), app switcher and close-all, calculator typed with the real keyboard (12*(3+4) = 84), ESC goes back then closes, notes persisted to disk and found by search, wrong PIN rejected, right PIN accepted, PIN not in settings file, 3 themes, P opens the phone inside a singleplayer world, in-game toast while closed.
Live part: the phone registers on the backend and its WebSocket goes live; a second user (scripted HTTP client) sends a friend request (arrives live as a notification), the phone accepts, the friend messages (arrives live while the phone is closed), and a reply typed into the phone's Messages app reaches the friend.

Screenshots: `client-mod/build/run/clientGameTest/screenshots/`. Report: `client-mod/build/run/clientGameTest/craftphone-gametest.txt`.

## What the backend test checks
Registration, case-insensitive unique usernames, wrong password, auth required, strangers can't chat, search, friend request and acceptance with live events, presence, one direct chat per pair, live message delivery, idempotent resend, ordering and catch-up, unread counts, third user can't read the chat, edit/delete permissions with live events, gift ownership and idempotency and daily cooldown, blocking stops messages and requests, refresh rotation and reuse detection, logout kills the token, error envelope and validation.

## Not tested yet
Two Minecraft clients at once; two physical computers; latency/packet-loss simulation; mod compatibility with other mods (Sodium etc.); UI scale and resolution matrix beyond the 854x480 test window; Docker Compose; sleep timeout; PIN lockout delay; gifts UI; group admin endpoints; session/password/account-deletion endpoints.
