# Progress log

## 2026-12-16 (session 1, restarted from empty)
No files from an earlier attempt existed anywhere on the machine, so the project started from scratch.
- Done: client mod foundation and 22 apps; backend with auth, friends, chat, gifts, realtime; OpenAPI and WebSocket contracts; Docker Compose; docs.
- Verified: unit tests, real-client game test (34 checks), live client-to-backend test (6 more checks), backend tests on H2 and PostgreSQL 17.12.
- Voice calls (M5): Opus relay design, backend signalling + relay, client audio engine, Phone app, call screen, settings. Verified by unit tests (13), backend call tests, and the live game test (51 checks incl. a real call).
- Echo cancellation: pure-Java AEC, simulation-tested.
- Physical phone and discovery (0.4.0): held 3D phone with live screen in first and third person, keys/clicks/pause-menu button, safety resets, cosmetics, optional server companion (item + relay); backend discovery, privacy and Minecraft linking; Discover app. Verified by unit tests, backend tests (incl. PostgreSQL), and a live run with two real Minecraft clients on different worlds and then on one LAN world.

## 2026-12-16 to 2026-12-24 (0.5.0)
Each part has a report in `reports/` with design, tests, measurements and limits.
- Held phone: rounded 3D body, the real phone screen live in the hand, then bigger with sharper text (`phone-model.md`, `live-screen.md`). It no longer uses the hotbar.
- Client fixes: home screen for every window size, drag and drop, notes editor, push-to-talk everywhere, quieter game sounds in calls, sign-in token in the Windows Credential Manager, Gifts tests (`client-fixes.md`).
- Backend: calls survive a restart with Redis, shared state through Redis, cleanup of empty groups (`backend-reliability.md`).
- Video calls (`video-calls.md`), Simple Voice Chat (`svc.md`), Recording Studio (`recording.md`), in-phone browser (`browser.md`).
- End-to-end encryption for messages, calls and video (`e2ee.md`), reviewed in four rounds by a second agent, not by a professional auditor.
- Echo cancellation with WebRTC and the PC's real sound output as reference, game sound in recordings (`aec.md`).
- Final check of everything together, issue by issue: `final-report.md`.
- Next: see TODO.md.

## 2026-12-25 (0.6.0)
- Online apps play in the phone with the PC's own Edge or Chrome (`browser.md`, first part); smoother opening and closing.

## 2026-12-26 (0.7.0)
- Text between a Paper server's players and phones on any server: plugin, relay settings, receipts, runbook (`deployment/relay/README.md`). Tested on a real Paper 1.21.11 server on one PC (`client-mod/paper-test.sh`); not yet over the internet.

## 2026-12-26 (0.7.1)
- The phone stays still while the player turns and walks; walking and looking around while it is open.
