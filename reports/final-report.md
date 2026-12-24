# Final report: the 17 issues and video calls

Version 0.5.0, 24 December 2026. The numbers of the final test runs are in [TESTING.md](../TESTING.md); each section links to the detailed
report with files, measurements and limits.

**Done and tested** means: checked by automated tests in the real game or against the real backend, with the result written down.

| # | Issue | Result |
|---|---|---|
| 1 | Echo with speakers | Fixed in simulation; **not checked on real speakers** |
| 2 | Slow realignment after timing jumps | Under 0.5 s for all large jumps with call sound, for 104 of 112 with game sound |
| 3 | Push-to-talk with the phone open | Done and tested |
| 4 | Game sounds not lowered in calls | Done and tested |
| 5 | No end-to-end encryption | Done and tested; not professionally audited |
| 6 | Backend restart ends calls | Done and tested, needs Redis |
| 7 | No video calls | Done and tested with a generated picture; **no real camera picture yet** |
| 8 | No browser in the phone | Done and tested on Windows |
| 9 | Home screen at small sizes | Done and tested |
| 10 | No drag and drop | Done and tested |
| 11 | Notes types only at the end | Done and tested |
| 12 | Rate limits per backend | Done and tested |
| 13 | Online status per backend | Done and tested |
| 14 | Empty groups stay | Done and tested |
| 15 | Sign-in token in a JSON file | Done and tested on Windows |
| 16 | Docker Compose never run | **Still not run**: Docker is not installed |
| 17 | No tests for the Gifts app | Done and tested |

## 1. Echo cancellation
- **Issue:** only checked in simulated rooms; removed the call's own sound but not Minecraft or other programs.
- **Root cause:** the canceller was given only the call's sound as "what the speakers play", and it slipped out of step because the
  clocks of microphone and speakers run at slightly different speeds.
- **Fix:** WebRTC's echo cancellation, noise suppression and automatic volume. What counts as echo is now everything Windows plays. The old
  canceller stays as fallback. The call screen says which one runs.
- **Files:** `voice/VoiceProcessor`, `WebRtcProcessor`, `LoopbackCapture`, `AudioTimeline`, `EchoAligner`, `AudioEngine`.
- **Tests:** simulated rooms with clock drift; ten minutes on the real microphone and sound output.
- **Result:** echo with game sound is reduced by 51 dB instead of 3.6 dB (simulated). No lost sound or leaks in ten minutes on real devices.
- **Limits:** the test PC plays on a headset its microphone cannot hear, so removal on real speakers is unmeasured. When both talk at once on
  speakers, your own voice gets about 6 dB quieter. Details: [aec.md](aec.md).

## 2. Audio synchronisation
- **Issue:** after a jump in timing the echo came back for a long time.
- **Root cause:** the old canceller looked for the new delay too rarely (median 1.6 s).
- **Fix:** a search every 40 ms over half a second; the last 240 ms are replayed to the canceller, so it is right at once.
- **Files:** `voice/EchoAligner`, `voice/AudioTimeline`.
- **Tests:** 448 simulated jumps.
- **Result:** jumps of 20 to 280 ms: 112 of 112 in under 500 ms with call sound (median 140 ms), 104 of 112 with game sound (worst 1 s).
  Jumps of 3.5 to 8 ms: 101 and 95 of 112.
- **Limits:** the 500 ms target is missed for some jumps while game sound plays. Deciding earlier caused wrong moves.

## 3. Push-to-talk
- **Issue:** worked only with the phone closed.
- **Root cause:** Minecraft updates its key states only during play, not while a screen is open.
- **Fix:** the key is read directly every tick; ignored while you type. Hold or toggle. In a Simple Voice Chat group the same key counts.
- **Files:** `voice/PushToTalk`, two input mixins, `ui/CallScreen`, `ui/CallIndicator`.
- **Tests:** a real call with a friend counting packets, phone open and closed.
- **Result:** sound arrives while the key is held, in both cases (68 and 67 packets in 1.5 seconds); silence within two ticks of letting go.
- **Limits:** keys bound by scan code are not supported. Details for 3, 4, 9, 10, 11, 15 and 17: [client-fixes.md](client-fixes.md).

## 4. Lowering game sounds
- **Issue:** Minecraft stayed loud during calls.
- **Root cause:** never built.
- **Fix:** each sound category is lowered by its own amount while a call has sound, with a smooth fade. Your volume settings are never changed.
- **Files:** `voice/DuckRamp`, `voice/GameAudioDucker`, `mixin/SoundSystemMixin`, `apps/DuckingSection`.
- **Tests:** the sound system's real volumes during a real call, including a changed setting mid-call.
- **Result:** ambient at 30 %, music at 16 % (from 80 %); exactly back to your values after the call.
- **Limits:** not judged by ear.

## 5. End-to-end encryption
- **Issue:** the backend could have listened to calls.
- **Root cause:** only the connection to the server was encrypted, not the content.
- **Fix:** messages, call sound and video set-up are encrypted between the phones with published standards (MLS RFC 9420, SFrame RFC 9605) and the
  Bouncy Castle library. Safety numbers to compare; warnings when keys change. Without keys nothing is sent.
- **Files:** `client-mod/.../e2ee/`, `voice/CallManager`, `backend/.../e2ee/`, migration `V5__e2ee.sql`.
- **Tests:** two real clients through a recorder, then a search of traffic, database, log and game folder; 19 tests with a hostile server; an
  upgrade of a real old database.
- **Result:** no message text, sound or key found in anything the server saw.
- **Limits:** a second agent reviewed the code four times, but there was no professional audit. The server still sees who talks to whom and when.
  Sound in a Simple Voice Chat group is not end-to-end encrypted, and the call screen says so. Old messages stay readable to the server. Details:
  [e2ee.md](e2ee.md).

## 6. Backend restarts
- **Issue:** a restart ended every call.
- **Root cause:** calls lived in the memory of one backend process.
- **Fix:** call state lives in Redis with safe simultaneous changes; the mod reconnects and rejoins the same call.
- **Files:** `backend/.../calls/CallService`, `CallState`, `VoiceRelay`, `shared/`, mod `voice/CallRecovery`.
- **Tests:** two Minecraft clients in a call while the backend process is killed with `kill -9`; also a call across two backends, one of them lost.
- **Bad network:** the two-client test also passes with 150 ms delay and a stall of 0.7 s every 8 s, without a restart and without video.
- **Result:** same call, two participants, no duplicates; sound back about 8 seconds after the backend is ready.
- **Limits:** without Redis a restart still ends calls. The sound pauses during the restart. Tested with a Redis stand-in, not a real Redis server.
  Details for 6, 12, 13, 14 and 16: [backend-reliability.md](backend-reliability.md).

## 7. Video calls
- **Issue:** missing.
- **Root cause:** never built.
- **Fix:** WebRTC directly between the players, up to four people, graphics card encoding, automatic quality, small picture while you play, full
  screen, camera choice and test.
- **Files:** `client-mod/.../video/`, `backend/.../calls/RtcController`.
- **Tests:** two Minecraft clients and a third participant with a generated moving picture; camera loss, mute, camera off, minimise.
- **Result:** 1280x720 at 30 pictures a second in both directions, live in full screen, on the held phone and minimised.
- **Limits:** the one webcam that could be opened gave only black pictures, so nobody has seen a real face in it yet. No 4K camera here, so 4K sending is not tested and not
  offered without one. Video on a bad network and TURN are not tested. Details: [video-calls.md](video-calls.md).

## 8. Browser
- **Issue:** web apps opened in the normal browser.
- **Root cause:** Minecraft has no browser, and the known browser mods load Chromium into the game itself.
- **Fix:** Chromium runs in a separate process with reduced Windows rights and draws into the phone. Tabs, private tabs, downloads that ask first.
- **Files:** `client-mod/.../browser/`, `client-mod/.../browserhost/`, `apps/BrowserApp`.
- **Tests:** 76 checks in the game, including YouTube, a killed page, a killed browser and leftovers.
- **Result:** pages work, the game keeps running when the browser dies, no process stays behind.
- **Limits:** downloads 171 MB on first use, after asking. Chromium's own sandbox is not available in this form. No H.264, so Twitch and TikTok
  probably don't play. Google blocks signing in from such browsers; the app offers your normal browser. Details: [browser.md](browser.md).

## 9. Home screen at small sizes
- **Issue:** two rows of icons and cut-off names at 854x480.
- **Root cause:** fixed columns, icon size and clock height.
- **Fix:** columns, rows and icon size follow the space; names take two lines, the full name shows on hover; a list of all apps.
- **Files:** `ui/HomeLayout`, `ui/HomeScreen`.
- **Tests:** 5 window sizes with 3 GUI scales, every page visited.
- **Result:** at least three rows, every app reachable in all 15 combinations.
- **Limits:** pages break in other places when the window size changes.

## 10. Drag and drop
- **Issue:** apps could only be moved through a menu.
- **Root cause:** the phone's buttons reacted on press, so there was no dragging.
- **Fix:** hold, move and drop; folders, dock, pages; the menu stays for keyboard users.
- **Files:** `ui/HomeScreen`, `ui/HomeLayout`, `ui/Ui`.
- **Tests:** real mouse drags in the game; 2000 random changes that must never lose an app.
- **Result:** all pass; the layout is still there after a restart.
- **Limits:** no folders inside folders; the clock is the only widget.

## 11. Notes
- **Issue:** typing always happened at the end.
- **Root cause:** Notes used the one-line text field.
- **Fix:** a real editor with cursor, selection, copy and paste, undo, scrolling, autosave and drafts. Found on the way and fixed: quitting right
  after typing could bring back an older version of the note.
- **Files:** `ui/TextEditor`, `ui/TextArea`, `apps/NotesApp`, `os/JsonStore`.
- **Tests:** your acceptance script with real keyboard and mouse; 17 unit tests; `JsonStoreTest`.
- **Result:** the saved text matches exactly.
- **Limits:** no input methods for Chinese or Japanese, no formatting. The message field is still one line.

## 12 and 13. Rate limits and online status across backends
- **Issue:** each backend counted requests and online players for itself.
- **Root cause:** both lived in the memory of one process.
- **Fix:** both live in Redis. Online status is a lease that runs out by itself when a backend dies.
- **Files:** `backend/.../shared/`, `common/RateLimiter`, `realtime/Presence`.
- **Tests:** three backends on one Redis stand-in; the same tests fail on purpose without sharing.
- **Result:** the sixth request is refused on every backend; messages arrive exactly once; offline is noticed after a crash.
- **Limits:** Redis is a single point of failure. While it is down, limits are counted per backend and calls cannot start.

## 14. Empty groups
- **Issue:** groups stayed after all members had deleted their accounts.
- **Root cause:** deleting an account removed the membership but nobody looked at the group.
- **Fix:** empty conversations are removed in the same step, a group without owner gets a new one, an hourly job repairs leftovers.
- **Files:** `chat/ConversationLifecycle`, `maintenance/CleanupJob`, migration `V4__lifecycle.sql`.
- **Tests:** both of your acceptance cases, and running the job twice.
- **Result:** all pass on H2 and PostgreSQL.
- **Limits:** deleting an account also deletes that person's messages in groups, as before.

## 15. Sign-in token
- **Issue:** the token was in a readable JSON file.
- **Root cause:** `BackendClient` wrote it there.
- **Fix:** Windows Credential Manager (Keychain on macOS, Secret Service on Linux). Old files are moved over once. If no store works, you
  stay signed in only until the game closes, and the app says why.
- **Files:** `net/CredentialStore`, `WindowsCredentialStore`, `CommandCredentialStore`, `TokenVault`, `BackendClient`.
- **Tests:** a real round trip through the Credential Manager; migration; sign-in after a restart in the game.
- **Result:** no token on disk.
- **Limits:** macOS and Linux only tested with a stand-in.

## 16. Docker Compose
- **Issue:** never executed.
- **Root cause:** Docker is not installed on this PC, and installing it needs you at the PC.
- **Done so far:** Redis, health checks and an optional second backend were added; the file parses; the exact health check
  command was run against a real backend and noticed a missing Redis.
- **Result:** **not verified.** The images were never built and the containers never started.
- **What is left:** install Docker Desktop, then run `docker compose up` as described in [DEPLOYMENT.md](../DEPLOYMENT.md).

## 17. Gifts
- **Issue:** no automated test of the app itself.
- **Root cause:** never written. Writing it showed seven bugs, among them a Send button that stayed clickable and an app that did not show a gift arriving.
- **Fix:** all seven fixed.
- **Files:** `apps/GiftsApp`, `net/BackendClient`, test `GiftsCheck`.
- **Tests:** real clicks in the game with a second account; no connection, no answer, blocked, not a friend, too many requests, signed out elsewhere.
- **Result:** each gift arrives once, also after three fast clicks or a retry.
- **Limits:** the sending animation is not checked.

## Phase 1: Simple Voice Chat, Recording Studio, phone

| Part | Result | Limits |
|---|---|---|
| Simple Voice Chat | Calls between players on the same server move into a private group through its official API; never two sounds at once; otherwise CraftPhone's own way. Tested on LAN and on a dedicated server ([svc.md](svc.md)) | The server needs the CraftPhone jar too |
| Recording Studio | Real 3840x2160 at 60 pictures a second, sound within one picture of the video, pause, recovery after a crash, library ([recording.md](recording.md)) | Needs FFmpeg installed. 31 pictures were lost in the first second. 21 % fewer pictures a second in the game while recording 4K |
| Recording a call | Everyone must agree; then the other person's voice really is in the file (measured); the recording is always visible; it stops when someone withdraws | A third person joining during a recording and consent in a video call were not tried in the game |
| Game sound in recordings | This game only, or everything you hear, without extra software ([aec.md](aec.md)) | Web pages in the phone's browser are not part of "this game only" |
| Phone in the hand | Real 3D model with the live interface, held in the off hand, no hotbar slot ([phone-model.md](phone-model.md), [live-screen.md](live-screen.md), [polish.md](polish.md)) | It covers a shield or torch in that hand |

## Other problems found and fixed on the way
- With Simple Voice Chat installed, CraftPhone's keys for calls also triggered voice chat's keys. New defaults, and a test that checks all keys.
- Every recording during a call now needs consent, whatever is recorded.
- A web page could have tricked the browser's clean-up into unlocking files elsewhere on the PC.
- Game sound in recordings was 15 ms behind the picture, and a finished recording was briefly named by a file about to be deleted.
- A caller could stay on "Calling..." although the other person had answered at once.
- A note could lose its last words when the game was closed.
- The "Left / right" setting moved the arm the opposite way from the phone in the left hand.
- The camera driver can hang; opening a camera now gives up after ten seconds and the call goes on.

## What you can do to finish the rest
1. Docker: install Docker Desktop and run the Compose file.
2. Video: make one call with a working webcam.
3. Echo: make one call on speakers instead of a headset.
4. Minecraft account linking: try it once with your own account.
