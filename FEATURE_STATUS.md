# Feature status (2026-12-16)

Labels: **Tested** = complete and tested; **Implemented** = built, not fully tested; **Partial**; **Blocked** (external requirement); **Planned**; **Unsupported**.

"Game test" = automated run of the real Minecraft 1.21.11 client (`runClientGameTest`). "Backend test" = HTTP + WebSocket test with two users on H2 and on PostgreSQL 17.

## Phone OS
| Feature | Status | Evidence |
|---|---|---|
| Open with M (rebindable; was P, which is vanilla's Social Interactions key), ESC back/close, no input leaks to the game while typing | Tested | game test |
| Lock screen: clock, date, notification previews, unlock animation | Tested | game test |
| PIN lock (PBKDF2, never stored in plain text), wrong-PIN delay after 5 tries | Tested (lockout delay not tested) | game test |
| Sleep timeout auto-lock | Implemented | |
| Home: clock widget, search, paged grid, dock, unread badges | Tested (render) | game test screenshots |
| Rearrange apps / dock (right-click an icon) | Implemented | |
| App switcher (recents, close, close all) | Tested | game test |
| Notification shade, notification centre, per-app mute, DND, sound | Implemented (posting tested) | game test |
| In-game notification toast while phone is closed | Tested | game test screenshot |
| 10 themes + accent override + phone size + reduced motion | Tested (3 themes rendered) | game test |
| Global search (apps, settings, notes, tasks, events, bookmarks, waypoints, servers, friends) | Tested (notes) | game test |
| Settings persist across restarts | Implemented (file writes tested) | game test |
| Widgets beyond the home clock (friends, weather, media) | Planned | |
| Drag-and-drop icons, folders | Planned | |

## Physical phone (0.4.0)
| Feature | Status | Evidence |
|---|---|---|
| 3D phone in first person (box model, case texture tinted with the body colour, camera bump, glowing live screen), hand drawn under it | Tested | game test screenshots |
| Take out / put away (H), open (M, right-click, G interact key, Phone button on the pause menu), close (Esc, Close key, Left Alt mouse-mode key) with animations | Tested | game test drives each with real input |
| States: stored, taking out, held, opening, open (locked / unlocked), closing, putting away; no duplicate screens, reversible take-out | Tested | unit tests + game test |
| Live held screen: lock screen, home (real app glyphs and colours), current app, call (ringing pulse), always-on clock, notification badge and glow, screen-off and unlock animations, brightness | Tested | unit tests (painter) + screenshots |
| Mouse returns to Minecraft after closing; keys never fire from chat or other screens | Tested | game test |
| Safety: death and disconnect store the phone at once; dimension change, underwater, gliding, sleeping put it away (setting); switching hotbar slot puts a main-hand phone away | Tested (death, dimension, hotbar) | game test |
| Third person: phone in the hand, arm raised (higher while open), main or off hand | Tested (own player, F5) | game test screenshots |
| Other players see your phone: via the server companion | Tested | two-client test: A sees B holding the phone |
| Other players see your phone without the companion (linked accounts, mutual sighting via the backend) | Implemented; backend logic tested | needs two real Microsoft accounts to test live |
| Settings: hand, size, position x/y/z, tilt, model (4), colour (10), case (6), wallpaper (8), brightness, always-on display, animation speed, open method, prompt, left-click opens, auto put-away, sounds | Implemented (cosmetics rendered in a test) | game test screenshot |
| Optional server companion: same jar on a server adds the `craftphone:phone` item (crafting recipe, /give) and the held-phone relay | Tested (in singleplayer and LAN) | game tests; a dedicated server was not run |

## Apps
| App | Status | Notes |
|---|---|---|
| Calculator | Tested | keyboard + buttons; parser unit-tested |
| Notes | Tested | local file |
| To-do, Calendar | Implemented | local files |
| Clock (world clock, stopwatch, timer with notification) | Implemented | |
| Weather (Open-Meteo, real data) | Implemented | needs internet |
| Browser front-end (search engine choice, bookmarks, history, private mode) | Implemented | opens pages in the system browser |
| YouTube, Twitch, TikTok, Google, Discord | Implemented as launchers | search and links on the official sites; no embedded players, no account connection |
| Servers (reads servers.dat), Waypoints (user-saved coordinates), Gallery (screenshots) | Implemented | local only |
| Account (register, sign in, profile, status) | Tested | game test against live backend |
| Friends (requests, search, profile, remove, block, report) | Tested (request + accept) | game + backend tests |
| Discover: search by username, display name or verified Minecraft name; filters (online, in game, on phone); suggestions (mutual friends, met in game, newcomers); online list; recently met | Tested (search, profile, add friend from two real clients) | two-client game test + backend tests |
| Profiles: CraftPhone status and Minecraft activity shown separately, verified Minecraft name and skin face, mutual friends, add / cancel / accept / decline / remove / block / unblock / report, message, call, gift | Tested (add, accept, view) | two-client game test + backend tests |
| Privacy & status settings: who can find me, who sees my status, who sees my server, activity, mutual friends, recently met, phone in hand, friend requests | Tested (backend enforcement) | backend tests |
| Minecraft account linking (Mojang server-join check) | Implemented; verified against a fake Mojang server | needs a real signed-in Minecraft account to try live |
| Messages (direct, groups, live delivery, reply, edit, delete for everyone, typing, read state, retry on failure) | Tested (live receive + reply from the phone) | game + backend tests |
| Gifts (collection, send, history, daily claim, animation) | Backend tested; app implemented | |
| Phone: 1:1 voice calls (ring, answer, decline, hang up, mute, duration, call screen over lock screen, in-game call/mic indicator) | Tested | game test: real client in a call with a scripted friend, audio measured both ways |
| Phone: call history (missed/incoming/outgoing), contacts, Call button in chats | Implemented | |
| Group voice calls (up to 8, from a group chat) | Implemented; backend relay is multi-party, not tested with 3+ people | |
| Audio settings: mic/speaker selection, call volume 0-200%, noise gate, push-to-talk key, microphone loopback test | Implemented | real microphone capture not covered by automated tests |

## Backend
| Feature | Status |
|---|---|
| Register/login/logout, refresh rotation + reuse detection, sessions list/revoke, password change, account deletion | Tested (except sessions/password/deletion endpoints: Implemented) |
| Rate limiting (auth, messages, friend requests, gifts, reports) | Implemented (in-memory, single instance) |
| Friends, requests, blocks, privacy of presence and profile | Tested |
| Discovery (search, suggestions, online, encounters), presence privacy (status/activity/server audiences), friend notices (rejected/cancelled/removed), Minecraft link (hasJoined), nearby with mutual sightings; migration V3 on H2 and PostgreSQL 17 | Tested |
| Conversations, ordering, idempotent send, catch-up, unread, edit/delete, membership privacy | Tested |
| Group admin (rename, add, remove/leave) | Implemented |
| Gifts: ownership, idempotent transfer, daily cooldown | Tested |
| Reports stored for moderators | Implemented; no moderator UI or suspension endpoints yet |
| Calls: signalling, ring timeout, decline/cancel/missed, history, Opus relay with mute enforcement, packet size and rate limits, outsiders refused | Tested |
| Docker Compose deployment | Implemented, **not run** (Docker not installed on the build machine) |

## Not built yet
| Feature | Status | Why / what it needs |
|---|---|---|
| Echo cancellation | Implemented, tested in simulation | Pure-Java adaptive filter with delay alignment and residual suppression; 40+ dB echo reduction in simulated rooms, local voice kept during double talk. Not yet tried by a person on real speakers. Cannot remove Minecraft's own sounds. |
| Automatic gain control | Planned | |
| Video calls | Planned | |
| Minecraft audio ducking during calls | Planned | |
| Embedded browser (JCEF / off-screen Chromium) | Planned | Needs a prototype for native packaging and off-screen rendering into a GUI texture. |
| Embedded YouTube/Twitch/TikTok players | Blocked | Depends on the embedded browser; YouTube/Twitch need API keys/parent domains. |
| Google, Discord, Twitch OAuth account connections | Blocked | Need app registrations (client IDs/secrets) owned by the user. |
| App marketplace, signed extension SDK | Planned | |
| Voice messages, attachments/images, translation | Planned | |
| Windows Credential Manager for the refresh token | Planned | Currently a file in config/craftphone/data (see SECURITY.md). |
| Moderator tools (suspensions, appeals, audit UI) | Planned | |
| Two separate physical PCs test | Not done | Two real Minecraft clients were tested on one PC (own worlds, then LAN). |
