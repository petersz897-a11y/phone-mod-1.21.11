# Feature status (2026-12-16)

Labels: **Tested** = complete and tested; **Implemented** = built, not fully tested; **Partial**; **Blocked** (external requirement); **Planned**; **Unsupported**.

"Game test" = automated run of the real Minecraft 1.21.11 client (`runClientGameTest`). "Backend test" = HTTP + WebSocket test with two users on H2 and on PostgreSQL 17.

## Phone OS
| Feature | Status | Evidence |
|---|---|---|
| Open/close with P (rebindable), ESC back/close, no input leaks to the game while typing | Tested | game test |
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
| Minecraft account verification | Planned | Needs Microsoft/Xbox OAuth app registration. |
| Optional server companion (phone item, server events) | Planned | |
| App marketplace, signed extension SDK | Planned | |
| Voice messages, attachments/images, translation | Planned | |
| Windows Credential Manager for the refresh token | Planned | Currently a file in config/craftphone/data (see SECURITY.md). |
| Moderator tools (suspensions, appeals, audit UI) | Planned | |
| Two separate physical PCs test | Not done | Live test used the real client plus a scripted second user against a real backend. |
