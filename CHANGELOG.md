# Changelog

## 0.1.0 - 2026-12-16
First working build.
- Client mod for Minecraft 1.21.11: phone frame, lock screen with PIN, home screen with pages and dock, app switcher, notification shade and in-game toasts, 10 themes, settings, global search.
- 22 apps: Messages, Friends, Account, Gifts, Browser, Google, YouTube, Twitch, TikTok, Discord, Notes, To-do, Calendar, Calculator, Clock, Weather, Servers, Waypoints, Gallery, Search, Alerts, Settings.
- Backend (Spring Boot 4.2, PostgreSQL/H2): accounts with rotating tokens, friends, blocks, reports, direct and group chat with ordered idempotent delivery, presence, typing, gifts with idempotent transfers, WebSocket events.
- Fixed during testing: start-up crash from querying GLFW before it was initialised; typing going to a hidden field after switching apps; app content drawing over the navigation bar; refresh-token reuse revocation being rolled back.
