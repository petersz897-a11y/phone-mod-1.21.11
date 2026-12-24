# Project plan

| Milestone | Scope | State |
|---|---|---|
| M1 Foundation | Repo, Fabric 1.21.11 build, phone OS shell, UI toolkit, themes, settings | Done, tested |
| M2 Local apps | Calculator, notes, to-do, calendar, clock, weather, browser launcher, Minecraft utilities, search | Done (some untested, see FEATURE_STATUS) |
| M3 Backend core | Accounts, tokens, friends, blocks, chat, gifts, realtime, migrations, Docker | Done, tested (Docker Compose never started) |
| M4 Client <-> backend | Account, Friends, Messages, Gifts apps; live events; notifications | Done, live-tested |
| M5 Voice | 1:1 and group calls (Opus relay), audio settings | Done; 1:1 tested live; echo cancellation done (simulation-tested) |
| M5b Physical phone and discovery | 3D phone in hand, held states, companion item and relay, Discover app, privacy, Minecraft linking | Done; tested with two real clients |
| M5c Video and voice chat | Video calls up to 4 people, Simple Voice Chat groups, WebRTC echo cancellation | Done; tested with two real clients and a generated picture, not with real webcams or speakers |
| M5d Encryption | Messages, calls and video end to end (MLS, SFrame) | Done, tested; no professional audit |
| M5e Recording Studio | Up to 4K60, sound, library, consent in calls | Done, tested |
| M6 Browser engine | Chromium inside the phone | Done for Windows x64, tested |
| M7 Platform | Marketplace/SDK, moderation tools, OAuth integrations | Planned |
| M8 Release hardening | Credential storage (done), several backends (done), compatibility with other mods, two-PC tests, legal docs | Partly done |
