# Feature status (1.6.0)

All of this is in the file for every Minecraft version from 1.19 to 1.21.11; how each one was tested is in [TESTING.md](TESTING.md).

Labels: **Tested** = complete and tested; **Implemented** = built, not fully tested; **Partial**; **Blocked** (external requirement); **Planned**; **Unsupported**.

"Game test" = automated run of the real Minecraft 1.21.11 client (`runClientGameTest`). "Backend test" = HTTP + WebSocket test with two users on H2 and on PostgreSQL 17.

## Phone OS
| Feature | Status | Evidence |
|---|---|---|
| Open with M (rebindable; was P, which is vanilla's Social Interactions key), ESC back/close, no input leaks to the game while typing | Tested | game test |
| Lock screen: clock, date, notification previews, unlock animation | Tested | game test |
| PIN lock (PBKDF2, never stored in plain text), wrong-PIN delay after 5 tries | Tested | game test |
| Sleep timeout auto-lock, not while a video plays | Tested | game test |
| Home: clock widget, search, paged grid, dock, unread badges | Tested (render) | game test screenshots |
| Drag-and-drop icons, folders, dock, clock widget; list of all apps | Tested | game test with a real mouse, 15 window sizes |
| App switcher (recents, close, close all) | Tested | game test |
| Notification shade, notification centre, per-app mute, DND, sound | Implemented (posting tested) | game test |
| In-game notification toast while phone is closed | Tested | game test screenshot |
| 10 themes + accent override + phone size + reduced motion | Tested (3 themes rendered) | game test |
| Global search (apps, settings, notes, tasks, events, bookmarks, waypoints, servers, friends) | Tested (notes) | game test |
| Settings persist across restarts | Implemented (file writes tested) | game test |
| Widgets beyond the clock (friends, weather, media) | Planned | |

## Physical phone (0.4.0)
| Feature | Status | Evidence |
|---|---|---|
| 3D phone in first person (rounded body, camera, buttons, glowing screen), hand drawn under it | Tested | game test screenshots |
| Take out / put away (H), open (M, right-click, G interact key, Phone button on the pause menu), close (Esc, Close key, Left Alt mouse-mode key) with animations | Tested | game test drives each with real input |
| States: stored, taking out, held, opening, open (locked / unlocked), closing, putting away; no duplicate screens, reversible take-out | Tested | unit tests + game test |
| Held phone shows the real phone screen live (all apps, calls, video); always-on clock, screen-off and unlock animations, brightness | Tested | unit tests + screenshots |
| Stays still while the player turns and walks, open then down in the corner, upright or on its side; walking, jumping, sneaking and looking around while it is open, letters stay letters while typing | Tested | game test, every frame measured |
| Hand in view behind the open phone, both hands when it lies on its side | Tested | game test screenshots |
| No hotbar slot used: held in the off hand, the selected item stays usable | Tested | game test |
| Mouse returns to Minecraft after closing; keys never fire from chat or other screens | Tested | game test |
| Safety: death and disconnect store the phone at once; dimension change, underwater, gliding, sleeping put it away (setting) | Tested (death, dimension) | game test |
| Third person: phone in the hand, arm raised (higher while open), main or off hand | Tested (own player, F5) | game test screenshots |
| Other players see your phone: via the server companion | Tested | two-client test: A sees B holding the phone |
| Other players see your phone without the companion (linked accounts, mutual sighting via the backend) | Tested with two games | two-client test, both directions; a stand-in answered for Mojang, so the link with two real Microsoft accounts is still untested |
| Settings: hand, size, position x/y/z, tilt, model (4), colour (10), case (6), wallpaper (8), brightness, always-on display, animation speed, open method, prompt, left-click opens, auto put-away, sounds | Implemented (cosmetics rendered in a test) | game test screenshot |
| Optional server companion: same jar on a server adds the `craftphone:phone` item (crafting recipe, /give) and the held-phone relay | Tested (singleplayer, LAN, dedicated server with two modded clients) | game tests; players without the mod can't join a Fabric server that has it |

## Apps
| App | Status | Notes |
|---|---|---|
| Calculator | Tested | keyboard + buttons; parser unit-tested |
| Notes (cursor, selection, scrolling, undo, drafts) | Tested | local file |
| To-do, Calendar | Implemented | local files |
| Clock (world clock, stopwatch, timer with notification) | Implemented | |
| Weather (Open-Meteo, real data) | Implemented | needs internet |
| Browser | Tested | see below; everything stays in the phone |
| YouTube, Twitch, TikTok, Google, Discord | Tested without an account | the official sites, in the phone; you sign in there yourself |
| Mouse wheel turns YouTube Shorts and TikTok videos; their "open the app" windows are answered with "Not now" | Tested without an account | on the real sites, in the PC's own Edge |
| Servers (reads servers.dat), Waypoints (user-saved coordinates), Gallery (screenshots) | Implemented | local only |
| Account (register, sign in, profile, status) | Tested | game test against live backend |
| Friends (requests, search, profile, remove, block, report) | Tested (request + accept) | game + backend tests |
| Discover: search by username, display name or verified Minecraft name; filters (online, in game, on phone); suggestions (mutual friends, met in game, newcomers); online list; recently met | Tested (search, profile, add friend from two real clients) | two-client game test + backend tests |
| Profiles: PhoneOS status and Minecraft activity shown separately, verified Minecraft name and skin face, mutual friends, add / cancel / accept / decline / remove / block / unblock / report, message, call, gift | Tested (add, accept, view) | two-client game test + backend tests |
| Privacy & status settings: who can find me, who sees my status, who sees my server, activity, mutual friends, recently met, phone in hand, friend requests | Tested (backend enforcement) | backend tests |
| Minecraft account linking (Mojang server-join check) | Implemented; verified against a fake Mojang server | needs a real signed-in Minecraft account to try live |
| Messages (direct, groups, live delivery, reply, edit, delete for everyone, typing, read state, retry on failure) | Tested (live receive + reply from the phone) | game + backend tests |
| Gifts (collection, send, history, daily claim, animation) | Tested | live game test + backend tests |
| Phone: 1:1 voice calls (ring, answer, decline, hang up, mute, duration, call screen over lock screen, in-game call/mic indicator) | Tested | game test: real client in a call with a scripted friend, audio measured both ways |
| Phone: call history (missed/incoming/outgoing), contacts, Call button in chats | Implemented | |
| Group voice calls (up to 8, from a group chat) | Tested: 8 people on the server, 3 in games | |
| Audio settings: mic/speaker selection, call volume 0-200%, noise gate, push-to-talk key, microphone loopback test | Implemented | real microphone capture not covered by automated tests |

## Backend
| Feature | Status |
|---|---|
| Register/login/logout, refresh rotation + reuse detection, sessions list/revoke, password change, account deletion | Tested (except sessions/password/deletion endpoints: Implemented) |
| Rate limiting (auth, messages, friend requests, gifts, reports, calls, keys), shared between backends | Tested (messages on two backends; Redis stand-in) |
| Presence and live calls shared between backends; empty groups removed; hourly cleanup | Tested (Redis stand-in) |
| Friends, requests, blocks, privacy of presence and profile | Tested |
| Discovery (search, suggestions, online, encounters), presence privacy (status/activity/server audiences), friend notices (rejected/cancelled/removed), Minecraft link (hasJoined), nearby with mutual sightings; migration V3 on H2 and PostgreSQL 17 | Tested |
| Conversations, ordering, idempotent send, catch-up, unread, edit/delete, membership privacy | Tested |
| Group admin (rename, add, remove/leave) | Implemented |
| Gifts: ownership, idempotent transfer, daily cooldown | Tested |
| Reports stored for moderators | Implemented; no moderator UI or suspension endpoints yet |
| Calls: signalling, ring timeout, decline/cancel/missed, history, Opus relay with mute enforcement, packet size and rate limits, outsiders refused | Tested |
| Docker Compose deployment (backend, PostgreSQL, Redis, optional second backend) | Implemented, **never started** (Docker not installed on the build machine) |

## Calls, video and voice chat (0.5.0)
| Feature | Status | Evidence |
|---|---|---|
| Video calls, 2 to 4 people: main picture, strip or grid, own picture, full screen, overlay while playing | Tested with a generated picture; **real webcams not tried** | two clients + a third participant |
| Camera choice with the camera's genuine sizes, test preview, warning when it disappears; adaptive quality; statistics | Tested (disconnection simulated) | unit + live tests |
| Call survives lost connections; with Redis also a killed backend | Tested with a Redis stand-in | backend tests, `restart-test.sh` |
| Simple Voice Chat: private group for a call, back to PhoneOS's sound when somebody leaves the server | Tested, LAN and dedicated server | live test `-PwithSvc` |
| Push-to-talk (hold or toggle) with any screen open | Tested | live test |
| Echo cancellation, noise suppression, automatic volume (WebRTC), with the PC's sound output as reference | Tested in simulated rooms; **not on real speakers** | `reports/aec.md` |
| Game sounds quieter during calls, per category | Tested | live test |
| End-to-end encryption of messages, call sound and video, safety numbers | Tested; not audited by a professional | unit tests incl. a hostile server, recorded network traffic |

## Recording Studio (0.5.0)
| Feature | Status | Evidence |
|---|---|---|
| Record the game, the game with phone, the phone only or the video call only; 720p to 4K at 30 or 60 fps | Tested, 3840x2160 at 60 fps with NVENC | files checked with ffprobe |
| Game sound (this game only, or everything you hear), microphone, call sound; one track or several | Tested on this PC | `reports/aec.md`, `reports/recording.md` |
| Camera app: viewfinder on the phone, photos and videos without HUD, hand and phone, front camera for selfies, zoom, upright or wide, looking around and walking while filming | Tested | game test: the photo compared with the bare view pixel by pixel, the video checked with ffprobe |
| Pause, crash recovery, library with thumbnails, storage limits | Tested | unit + game tests |
| Consent before a call is recorded, withdrawal at any time | Tested with two clients in a voice call; not in a video call or with three people | live test |

## App Store and cases (1.5.0)
| Feature | Status | Evidence |
|---|---|---|
| Games: list, download with size and SHA-256 check, update, remove, icon on the home screen | Tested with the folder `store/` handed out by the test | game test `-PgametestOnly=store`, unit tests |
| Eight games played in Edge, best scores kept, pause when left, no Internet | Tested | the same test; `node store/check.mjs` plays each for six minutes of game time |
| 13 cases in their animal's colours, each with a 3D figure that hangs from the corner, moves and swings, one of them the player's skin | Tested in the player's own hand; other players see a phone without a case | game test `-PgametestOnly=model`, unit tests |

## In-phone browser (0.6.0)
| Feature | Status | Evidence |
|---|---|---|
| Pages, tabs, taps, swipes, typing, copy and paste, full screen, downloads, private mode, sound | Tested on Windows x64 with Edge 159 | game test `-PgametestOnly=online` |
| Browser's own sandbox, recovery after a crash, nothing left running | Tested | game test |
| YouTube: 1080p in the phone; full screen on the phone lying on its side, up to 1440p in a 4K window | Tested | game test |
| Walking and turning while YouTube, Shorts and a full screen video play | Tested | game test on the real site |
| TikTok feed (576x1024, what the site sends), Twitch live stream (1080p) | Tested | game test |
| Discord and Google: the page opens | Tested up to the sign-in page | game test |
| Signed-in use, Discord voice, paid streaming (DRM) | Not tested | needs your accounts |
| Fallback without Edge or Chrome: downloaded Chromium | Tested | game test `-PgametestOnly=browser` |

## New in 1.0.0
| Feature | Status | Evidence |
|---|---|---|
| Chess, tic-tac-toe, 2048 alone; saved and resumed; take a move back | Tested | unit tests, game test with real clicks |
| Chess and tic-tac-toe against a friend | Tested with two games on one PC | live test |
| Voice straight between players, server as fallback | Tested with two games on one PC; **not over the internet** | unit tests, `restart-test.sh` |
| Texts written offline are sent later, once | Tested, with the server killed in between | unit tests, `restart-test.sh` |
| Account > Security | Tested with real clicks | live test |
| Public server: `setup.sh`, Docker Compose, TURN relay, release workflow | Tested on GitHub's Linux machines, including a call through the relay; **not on a server with a real address** | release workflow |

## Not built yet
| Feature | Status | Why / what it needs |
|---|---|---|
| Google, Discord, Twitch account connections | Blocked | Need app registrations (client IDs/secrets) owned by the user. |
| Video calls with more than 4 people | Planned | A media server; comparison in `reports/video-calls.md`. |
| App marketplace, signed extension SDK | Planned | |
| Voice messages, attachments/images, translation | Planned | |
| Moderator tools (suspensions, appeals, audit UI), password reset by email | Planned | |
| Two separate physical PCs test | Not done | Two real Minecraft clients were tested on one PC. |

## Messages with Minecraft servers (0.7.0)
| Feature | Status | Evidence |
|---|---|---|
| Relay: servers with a secret, invite code, messages kept while somebody is off, receipts, limits, log without text | Tested | backend test |
| Plugin core: both directions, phone, player, server and relay off in turn, wrong secret, limits, blocking, two servers | Tested | `server-plugin` tests with the real relay program |
| Plugin commands and chat lines in Minecraft | Tested | `paper-test.sh`: real Paper 1.21.11 server, real relay, real client |
| Phone: receipts, "Its owner can read this", muting one player, no calls to servers | Tested | game test |
| Voice for players without the mod | Planned | `deployment/relay/README.md` |
