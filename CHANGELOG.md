# Changelog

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
