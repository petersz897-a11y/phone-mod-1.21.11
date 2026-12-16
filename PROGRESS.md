# Progress log

## 2026-12-16 (session 1, restarted from empty)
No files from an earlier attempt existed anywhere on the machine, so the project started from scratch.
- Done: client mod foundation and 22 apps; backend with auth, friends, chat, gifts, realtime; OpenAPI and WebSocket contracts; Docker Compose; docs.
- Verified: unit tests, real-client game test (34 checks), live client-to-backend test (6 more checks), backend tests on H2 and PostgreSQL 17.12.
- Voice calls (M5): Opus relay design, backend signalling + relay, client audio engine, Phone app, call screen, settings. Verified by unit tests (13), backend call tests, and the live game test (51 checks incl. a real call).
- Echo cancellation: pure-Java AEC, simulation-tested.
- Physical phone and discovery (0.4.0): held 3D phone with live screen in first and third person, keys/clicks/pause-menu button, safety resets, cosmetics, optional server companion (item + relay); backend discovery, privacy and Minecraft linking; Discover app. Verified by unit tests, backend tests (incl. PostgreSQL), and a live run with two real Minecraft clients on different worlds and then on one LAN world.
- Next: see TODO.md.
