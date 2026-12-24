# Changelog

## Unreleased
- End-to-end encryption for messages, calls and video, with safety numbers. Migration V5. Older clients can neither read nor write in encrypted chats.
- "Hide message text" while recording now also covers the chat list, quoted replies, notification lists and the lock screen.

## 0.4.0 - 2026-12-16
- Physical phone: a 3D phone in your hand in first and third person, with a live screen (lock, home, apps, calls, always-on clock, notification glow) and animations for taking out, opening, closing, putting away, unlocking and screen off.
- Keys: H take out / put away, M open, G interact, Left Alt mouse mode, Close (unbound); right-click opens the held phone (left-click optional); Phone button on the pause menu; on-screen prompt. Default open key changed from P (vanilla Social Interactions) to M.
- Safety: death, disconnect and world changes store the phone; dimension change, water, gliding and sleeping put it away (setting); switching hotbar slot puts a main-hand phone away.
- Cosmetics: 4 models, 10 colours, 6 cases, 8 wallpapers, brightness, size, position, tilt, animation speed, sounds.
- Optional server companion (same jar on a server): `craftphone:phone` item with recipe, and other players see who holds a phone.
- Discover app: search by username, display name or verified Minecraft name; suggestions; online / in game / on phone; recently met. Profiles show CraftPhone status and Minecraft activity separately, mutual friends, and every friend action.
- Privacy & status settings; Minecraft account linking verified by Mojang; notices when a request is declined.
- Backend: discovery endpoints, presence privacy, activity frames, Minecraft link and nearby (mutual sighting), migration V3.

## 0.3.0 - 2026-12-16
- Echo cancellation for calls on speakers (pure Java, on by default, toggle in Settings > Calls & audio): frequency-domain adaptive filter (170 ms of room echo), foreground/background filters for double talk, automatic sound-card delay alignment up to 0.5 s, residual echo suppression. Adds 5 ms of latency.

## 0.2.0 - 2026-12-16
- Voice calls: Phone app (recents, contacts), Call button in chats, incoming/in-call screen (also over the lock screen), in-game call and microphone indicator, mute, push-to-talk key, group calls up to 8.
- Audio: Opus at 24 kbps with in-band error correction, jitter buffer with packet-loss concealment, adaptive noise gate, mic/speaker selection, call volume, microphone loopback test.
- Backend: call signalling and history (migration V2), Opus relay at /voice with mute enforcement and limits.
- Fixed: jitter buffer mis-numbered packets after any out-of-order arrival.

## 0.1.0 - 2026-12-16
First working build.
- Client mod for Minecraft 1.21.11: phone frame, lock screen with PIN, home screen with pages and dock, app switcher, notification shade and in-game toasts, 10 themes, settings, global search.
- 22 apps: Messages, Friends, Account, Gifts, Browser, Google, YouTube, Twitch, TikTok, Discord, Notes, To-do, Calendar, Calculator, Clock, Weather, Servers, Waypoints, Gallery, Search, Alerts, Settings.
- Backend (Spring Boot 4.2, PostgreSQL/H2): accounts with rotating tokens, friends, blocks, reports, direct and group chat with ordered idempotent delivery, presence, typing, gifts with idempotent transfers, WebSocket events.
- Fixed during testing: start-up crash from querying GLFW before it was initialised; typing going to a hidden field after switching apps; app content drawing over the navigation bar; refresh-token reuse revocation being rolled back.
