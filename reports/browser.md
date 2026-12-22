# In-phone browser (embedded Chromium)

Status: **working and tested in the real game** (Minecraft 1.21.11, Windows 11 x64). The Browser app renders real
web pages inside the phone (2D phone and the held 3D phone), with the old system-browser front-end kept as the
fallback.

## Library choice

| Option | Result |
|---|---|
| **jcefmaven 152.0.6** (JCEF 152.0.6.359, CEF 152.0.6, Chromium 152.0.7977.83) | **Chosen.** Maintained (released 2026), plain Java library, Java 21 fine. Licences: jcefmaven Apache-2.0; JCEF and CEF BSD-3-Clause; Chromium BSD-style plus its third-party licences (shipped as `LICENSE.txt`/`README.txt` in the Chromium folder). |
| MCEF Modern 0.3.3+mc1.21.11 (Modrinth `mcef-modern`, LGPL-2.1, bundles jcefmaven 146.0.10) | Read the source of the exact 1.21.11 build; **not run in game**. Rejected because it loads Chromium *inside* the Minecraft process (a native crash kills the game, and CEF can't be restarted in the same process), hard-codes `--disable-web-security` (turns off the same-origin policy for every page) and `--autoplay-policy=no-user-gesture-required`, offers one global request context only (no private tabs), and its game-exit hook calls `join()` on a failed start-up future. |
| Original MCEF (Modrinth `mcef`) | Last release is for 1.21.4 with Chromium 116; not available for 1.21.11. Not tried. |

## How it works

```
Minecraft JVM                                   helper JVM (craftphone-browser-host.jar)         Chromium processes
PhoneDisplay -> BrowserApp -> BrowserUi   --stdin JSON lines-->  BrowserHost: CefApp, tabs   -->  jcef_helper.exe --type=renderer (per site)
PageView: DrawContext.drawTexture         <--stdout JSON lines--  events (url/title/state/...)     --type=gpu-process, network, storage
         ^ GpuTexture.writeToTexture      <== shared memory file: RGBA frame of the visible tab (seq, tab, w, h, pixels)
```

- **Process model.** Minecraft never loads Chromium's native code. `BrowserEngine` starts a second JVM (the same
  `java` executable, `-Xmx192m`) running `dev.craftphone.browserhost.BrowserHost`; that JVM loads libcef and Chromium
  starts its own GPU, network, storage and one renderer process per site under it. Commands (create tab, navigate,
  mouse, key, zoom, JS) go over the helper's stdin, events come back on stdout, and the visible tab's pixels go
  through a memory-mapped temp file (`%TEMP%\craftphone-frame-<pid>.bin`, 9.2 MB, up to 1920x1200), converted
  BGRA to RGBA in the helper so Minecraft uploads the bytes as they are.
- **Isolation actually measured.** Killing a renderer (`TS_PROCESS_WAS_KILLED`): the page shows "Page crashed /
  Reload", the helper and Minecraft continue, Reload brings the page back in a new renderer. Killing the whole
  helper JVM: Minecraft keeps running, the app shows "Browser stopped / Restart / Open in system browser", no
  Chromium process is left behind, Restart brings the tab back. The helper exits on its own when Minecraft's
  process ends (parent watchdog + stdin EOF), so it can't outlive the game.
- **Not isolated:** Chromium's renderers run with `--no-sandbox` (JCEF on Windows has no sandbox helper), so the
  process split protects Minecraft from crashes, not the computer from a compromised renderer. Minecraft and the
  helper share the user account like any other app.
- **Resource release.** Closing the Browser app closes its tabs (renderers exit). Tabs not drawn for 2 minutes
  (phone put away) are suspended (closed in Chromium, address kept; private tabs are discarded). With no tab open
  for 60 s the helper JVM and every Chromium process stop. Leaving a world and quitting the game stop it at once.
  Up to 4 tabs; renderer processes capped at 4; V8 heap 512 MB per renderer. World exit is detected in the client tick
  (world becomes null), because the disconnect event was seen stopping the helper while a test world was being joined.
- **Rendering.** `PageView` draws the page with `DrawContext.drawTexture` through the normal phone UI, so it also
  appears on the held 3D phone (`LiveScreen` is marked dirty when a new frame arrives). The page is laid out
  360 CSS px wide with the app area's aspect (mobile layout); full screen uses one page pixel per window pixel.
- **Input.** Clicks, drags (with pointer capture), hover moves and the wheel are mapped from phone coordinates to
  page pixels (`WebPolicy.toPage`, unit-tested). Clicking the page gives it the phone's keyboard focus as a
  `Ui.Focusable`, so `PhoneDisplay.typing()` is true and push-to-talk stays quiet (also in full screen). Keys are sent
  with their scancode (JCEF on Windows ignores keys without one, e.g. Backspace, arrows, Enter, Ctrl shortcuts).
  Emoji and other non-BMP characters are inserted with `execCommand('insertText')` and titles/JS results cross JNI
  as ASCII escapes, because JCEF's JNI strings mangle surrogate pairs.

## Features in the app

Address bar with search (the existing Google/DuckDuckGo/Bing choice), back, forward, reload/stop, home, tabs
(new, private, switch, close), bookmarks and history (the existing store; private tabs record nothing), downloads
(confirmation card, saved to `<game>/craftphone/downloads` with a sanitised, non-overwriting name; progress in the
Downloads panel), zoom -/+, full screen (Esc returns), loading bar, page title, "Open in system browser" for the
current page, popups/`target=_blank` open as tabs, links to other apps (`mailto:`, `intent:` ...) are blocked with
an "Open outside Minecraft" offer, Google sign-in shows "Google doesn't allow signing in inside apps like this" with
the system-browser button. The YouTube/Twitch/TikTok/Google/Discord launchers open inside the phone when the in-phone
browser is on, with an "Open in system browser" button; Discord's `discord://` shortcut still goes outside.

Only `http`, `https`, `about`, `data` and `blob` load (the helper refuses `file:`, `chrome:` and others; the address
bar accepts only http/https). No `--disable-web-security`, no autoplay override, no header stripping: pages are top-level
documents in a normal Chromium, so sites' own rules apply.

## Install for players

Nothing extra to install: the helper's jars (3.3 MB: craftphone-browser-host, jcef-api, jcefmaven, gson,
commons-compress/io/codec/lang3) ship inside the CraftPhone jar as plain resources and are copied to
`<game>/craftphone/browser/host/`. The first time a player taps **Browse inside the phone**, the app says what it
will download, how big and where, and only then jcefmaven downloads Chromium from Maven Central:
**171 MB download (Windows x64), 372 MB unpacked**, into a short per-user folder shared by all instances:
`%LOCALAPPDATA%\CraftPhone\browser\jcef-152.0.6` (macOS `~/Library/Application Support/CraftPhone/browser`,
Linux `$XDG_DATA_HOME/craftphone/browser`). Cookies/cache: `...\browser\profile-<hash of game folder>`.
A short path is required: from the long test folder Chromium's `chrome_elf.dll` failed to load ("filename too long"),
and the cache folder could not be created. "Use system browser instead" in the menu turns it off again.

Binaries and licences: Chromium is **not** in the repository or the mod jar; it is downloaded by the player's
client from Maven Central (`me.friwi:jcef-natives-windows-amd64`, built by the jcefbuild project from CEF's
sources). Redistribution of those binaries by CraftPhone is therefore not happening; the folder carries Chromium's
and CEF's licence files. No profile, download or Chromium file is committed.

## Files

- `client-mod/src/browserHost/java/dev/craftphone/browserhost/` `BrowserHost` (helper main, protocol, handlers), `FrameSink` (shared frame), `Keys` (GLFW to AWT codes, scancodes); `org/cef/browser/CraftOsrBrowser` (window-less browser).
- `client-mod/src/main/java/dev/craftphone/browser/` `BrowserEngine` (helper process, tabs, idle release, crash handling), `PageView` (texture + input), `BrowserUi` (in-phone browser UI), `BrowserFullScreen`, `BrowserHooks` (tick, world exit, game exit), `WebTab`, `WebPolicy` (pure rules).
- Changed: `apps/BrowserApp` (consent, embedded mode, fallback), `apps/WebLauncherApp` (open inside), `CraftPhoneClient` (one line), `voice/PushToTalk` (one line), `build.gradle` (helper source set, `-PbrowserTest`).
- Tests: `src/test/.../browser/WebPolicyTest` (7 tests), `src/gametest/.../BrowserCheck`.

## Tests and real results

Unit: `WebPolicyTest` 7/7 (page size, coordinate mapping, scheme allow-list, Google sign-in rule, download names).

Game test `./gradlew runClientGameTest -PgametestOnly=browser` (or full run with `-PbrowserTest`), real Minecraft
window, real mouse/keyboard input through Fabric's test input, local page served by the test on 127.0.0.1:18107.
Final run (after merging main 4e80b2e; full game test with `-PbrowserTest`): **325/325 game-test checks passed, 49 of
them browser checks**; client unit tests 124 run, 0 failed, 1 skipped (pre-existing); backend tests 33/33. The live-backend
and two-client game checks were skipped (no `-PtestBackend`). Actual browser output, abridged:

```
PASS Chromium helper started (JCEF Version = 152.0.6.359 CEF Version = 152.0.6 Chromium Version = 152.0.7977.83)
helper ready after 441 ms; host pid 72368, Minecraft pid 62720
PASS Chromium runs as separate processes under the helper (6)
PASS mouse click on mapped coordinates runs page JavaScript (title 'clicked')
Web Audio after the click: {"ok":"running"} (a 440 Hz beep played through the speakers)
PASS clicking the page takes keyboard focus (counts as typing for push-to-talk)
PASS typed Unicode text incl. emoji reaches the page ("Hello Мир ñ 日本 🎉")
PASS page title with emoji reaches Minecraft intact
PASS one Backspace deletes the whole emoji
PASS mouse drag selects page text ({"ok":"Select this sentence by drag"})
PASS mouse wheel scrolls the page (scrollY 499)
HTML5 video + codec support: {"time":0.61,"w":160,"h264":false,"aac":false,"vp9":true,"av1":true,"opus":true}
permission requests (geolocation, microphone, notifications): ["no answer","denied:NotAllowedError","no answer"]
PASS file:// navigation blocked
PASS download asks for confirmation / saved under craftphone/downloads with a safe name / complete (100000 bytes)
PASS https://example.com loads over HTTPS; page is a secure context
PASS private tab does not see normal cookies; private tab adds no history; normal browsing is in history
PASS YouTube launcher opens inside the phone            -> https://m.youtube.com/
YouTube video element: {"time":12.06,"paused":false,"w":320,"h":240,"muted":true,"q":186}   (watch?v=jNQXAC9IVRw)
FPS with YouTube open in the phone: 60; phone home screen (tabs still alive): 59
PASS full screen opens; Esc returns from full screen to the phone
PASS killed renderer reported (TS_PROCESS_WAS_KILLED); helper still running; page reloads in a new renderer
PASS helper death detected: The browser engine stopped (code 1). Minecraft is fine.
PASS no Chromium processes left after the helper died; Restart; tab restored after the restart
Chromium processes: before 0, while browsing +5, after stop +0
PASS no Chromium or helper process leaks after close
PASS helper starts in a world; leaving the world stops the browser helper; no Chromium processes after world exit
PASS broken Chromium install fails cleanly: UnsatisfiedLinkError: Can't load library: ...\cp-broken-jcef...\chrome_elf.dll
PASS failure screen offers the system browser; other apps fall back to the system browser while Chromium can't start
```

After the game process exited, `tasklist /FI "IMAGENAME eq jcef_helper.exe"` reported no processes.
Screenshots (looked at): local page in the phone, typed text, download card, example.com, private tab, m.youtube.com
home, "Me at the zoo" playing in the phone, full screen, page-crashed state, browser-stopped state, page on the
held 3D phone in a world, start-failure state.

Sites tested: local test page, https://example.com, https://m.youtube.com (home and a video page).
FPS: measured on the title screen, where Minecraft caps menus at 60 FPS: 59-60 with YouTube open vs 58-59 on the
phone's home screen (three runs). So a page does not pull the game below that cap on this machine (RTX-class GPU);
it is not an uncapped benchmark, and in-world FPS with a page open was not measured separately.

## Limits and what was not verified

- **Permissions:** JCEF 152 exposes no permission handler, so CraftPhone can't ask the player. Measured: microphone
  denied (`NotAllowedError`); geolocation and notifications never answer (the page waits). Camera was not probed
  separately (same media path as the microphone).
- **Codecs:** the stock CEF build has no proprietary codecs: H.264 and AAC are unsupported (measured). YouTube works
  (VP9/AV1/Opus); Twitch and TikTok streams that need H.264 will likely not play. Twitch and TikTok were **not** opened
  in the test. DRM (Widevine) is not available.
- Audio plays through Chromium's own output, not Minecraft's sound system: Minecraft's volume sliders don't affect it.
- No right-click/context menu, no file uploads (the dialog is cancelled with a notice), no HTTP auth prompts, TLS
  errors are refused without an override, `<select>` dropdowns are composited from CEF's popup layer (not covered by
  a test), JS `confirm`/`prompt` answer "cancel" (alerts show as a notice).
- Text input via IME composition (Chinese/Japanese input methods) was not tested; typed characters arrive as finished
  characters.
- Only tested on Windows 11 x64; macOS/Linux paths are written but not run. Two Minecraft instances sharing one game
  folder would share one Chromium profile, which Chromium locks: the second one's browser would fail to start (not tested).
- The helper costs one extra JVM (heap capped at 192 MB; its real memory use was not measured) on top of Chromium while the browser is in use.
- The first start downloads 171 MB; offline start fails with a message and the system-browser fallback (the offline
  case itself was not run; the missing-natives case was).
- MCEF Modern was evaluated from its source code, not run in the game.
