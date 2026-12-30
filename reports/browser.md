# In-phone browser

Since 0.6.0 pages are drawn by the Edge or Chrome that is on the PC. The older solution, Chromium through JCEF, is now
the fallback; its report follows below, unchanged.

## Since 0.6.0: the PC's own browser

- **Why.** JCEF's Chromium has no H.264 and AAC, so TikTok and most of Twitch didn't play, and its sandbox can't be used.
  Edge is part of Windows, has all of it and is updated by Windows. Nothing is bundled or downloaded.
- **How.** `Cdp` starts `msedge.exe --headless=new` with its own profile and a private pipe (`--remote-debugging-pipe`), no
  port. `EdgeHost` speaks the DevTools protocol: pictures come as JPEG (quality 95) from `Page.startScreencast`, input goes
  through `Input.dispatch*`. When the game dies the pipe closes and Edge ends by itself (checked: within a second).
- **Sharpness.** One page pixel per pixel of the phone's screen texture (checked in the game: 1008 of 1008), laid out 384 CSS
  pixels wide like a phone. Full screen uses the window's own pixels, up to 3840x2160.
- **Speed.** Measured with a page in which everything moves: about 100 pictures a second in the phone, 84 at 2560x1440, 36 at
  3840x2160. Encoding in the browser is the limit at 4K.
- **YouTube's quality.** For a phone YouTube starts at 240p and climbs slowly. `SiteQuality` sets the player's own quality
  setting (1080p, in full screen up to 2160p), leaves a quality you picked alone and goes a step down for an hour when a
  video stalls (checked on throttled lines: 1080p to 720p at 1.6 Mbit/s, 4K to 1440p at 5 Mbit/s).
- **Links to other programs.** Edge asks "Open this program?" in a window nobody can see here, and the page takes no taps under
  it. A script in every page stops such links first; a content policy for frames stops them there (20 of 20 tries survived,
  0 of 20 without it).
- **First picture.** The first picture of a page that doesn't move could get lost while it loaded. The transmission now starts
  afresh when the page is ready (16 of 16 tries, 70 to 220 ms).
- **Not done.** Nothing hides that a program controls the browser, so sites may show puzzles; those are for the player.

# The fallback: embedded Chromium (0.5.0)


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
- **Security:** see "Protection" below: no Chromium sandbox (not possible with JCEF), but the helper and every
  Chromium process run at Windows' Low integrity level.
- **Resource release.** Closing the Browser app closes its tabs (renderers exit). Tabs not drawn for 2 minutes
  (phone put away) are suspended (closed in Chromium, address kept; private tabs are discarded). With no tab open
  for 60 s the helper JVM and every Chromium process stop. Leaving a world and quitting the game stop it at once.
  Up to 4 tabs; renderer processes capped at 4; V8 heap 512 MB per renderer. World exit is detected in the client tick
  (world becomes null), because the disconnect event was seen stopping the helper while a test world was being joined.
- **Rendering.** `PageView` draws the page with `DrawContext.drawTexture` through the normal phone UI, so it also
  appears on the held 3D phone (`LiveScreen` is marked dirty when a new frame arrives). The page is laid out
  360 CSS px wide with the app area's aspect (mobile layout); full screen turns the phone and uses one page pixel per window pixel of its screen.
- **Input.** Clicks, drags (with pointer capture), hover moves and the wheel are mapped from phone coordinates to
  page pixels (`WebPolicy.toPage`, unit-tested). Clicking the page gives it the phone's keyboard focus as a
  `Ui.Focusable`, so `PhoneDisplay.typing()` is true and push-to-talk stays quiet (also in full screen). Keys are sent
  with their scancode (JCEF on Windows ignores keys without one, e.g. Backspace, arrows, Enter, Ctrl shortcuts).
  Emoji and other non-BMP characters are inserted with `execCommand('insertText')` and titles/JS results cross JNI
  as ASCII escapes, because JCEF's JNI strings mangle surrogate pairs.

## Protection

### 1. The real Chromium sandbox: not possible with JCEF (checked in the sources)

- JCEF forces it off in native code: `java-cef/native/context.cpp` (master) sets `settings.no_sandbox = true` with the
  comment "Sandbox is not supported because: Use of a separate sub-process executable on Windows. Use of a temporary
  file to communicate custom schemes to the renderer process."
- CEF's own requirements (https://chromiumembedded.github.io/cef/sandbox_setup, Windows section): the same executable
  must be the browser process and every sub-process (`browser_subprocess_path` can't be used), the executable must link
  `cef_sandbox` and call `cef_sandbox_info_create()` itself; since M138 `cef_sandbox` can only be linked into apps built
  inside the Chromium toolchain, otherwise the client must be a DLL started by CEF's `bootstrap.exe` / `bootstrapc.exe`
  (`RunWinMain`/`RunConsoleMain` in `include/cef_sandbox_win.h`).
- Here the browser process is the Java VM (`javaw.exe`) and sub-processes are `jcef_helper.exe`: neither condition
  can be met without forking JCEF's native layer, building it in the Chromium toolchain and replacing the JVM as the
  browser process. Not a reasonable effort for this mod; so all Chromium processes keep `--no-sandbox`.

### 2. Low integrity (what is on)

- Before Chromium is loaded, the helper JVM lowers its **own** token to Low integrity (`OpenProcessToken`
  TOKEN_ADJUST_DEFAULT|TOKEN_QUERY, `SetTokenInformation(TokenIntegrityLevel, S-1-16-4096)`, through Minecraft's own
  JNA jar on the helper's class path; `LowIntegrity.java`). Every Chromium process inherits it.
- Only these folders get a Low label (`icacls <dir> /setintegritylevel (OI)(CI)L`, deliberately without `/T`, which follows junctions a hacked page could plant): the per-game work folder
  `%LOCALAPPDATA%\CraftPhone\browser\run-<hash>` (profile/cache, the helper's TEMP/TMP, the shared frame file, cef.log)
  and `<game>\craftphone\downloads`. Never the game folder, `LOCALAPPDATA` or `CraftPhone\browser` itself.
- The Chromium installation stays Medium (read-only for the Low processes). The first download and unpack happen at
  normal integrity, in a separate step, before any Low process exists.
- The helper is started with `javaw.exe`, so no console host (conhost.exe, which ran at Medium) hangs under it.
- After start, Minecraft reads the helper's integrity level from outside; if it is not Low, the helper is stopped.
  If lowering or labelling fails, the browser does **not** start: the app shows "Protection is off" with
  "Open in system browser" and "Continue without protection"; only that explicit choice (for this game session) runs
  the helper at normal integrity, and the menu then says "Protection: OFF (your choice)".
- **What it does not stop:** reading files the account can read (Low integrity blocks writing up, not reading:
  documents, browser profiles of other apps, `.minecraft` contents such as the launcher's account files could be read
  by a compromised renderer), network access (a compromised renderer can talk to the Internet and the local network),
  anything the Low folders contain (cookies of the in-phone browser, downloads), reading the screen/clipboard
  via Windows APIs that Low processes may still use, and attacks on Windows itself. It is a second line behind Chromium's
  same-origin rules, not a sandbox.

### 3. Pinned Chromium package

- CraftPhone downloads `jcef-natives-windows-amd64-<tag>.jar` itself from Maven Central and checks it against a SHA-256
  pinned in the mod (`ChromiumPackage`: `0dc2ce28766d267f551398e24af7a9bec244b888e651bd97a14ac2d128550875`, 171 200 308
  bytes; its SHA-1 matched Maven Central's published `.sha1` when it was pinned). Only after the hash matches is the
  jar put on the class path of a one-off "--install-only" helper, which unpacks it (jcefmaven's own downloader is given
  no mirrors and installation is skipped at normal start, so nothing unverified is ever fetched). A mismatch deletes
  the file and shows the error. Older installs without CraftPhone's verified marker are removed and reinstalled.
- Only Windows x64 is pinned; other platforms get a clear "only verified for Windows x64 so far" error.

### 4. Downloads

- Saved only directly inside `<game>\craftphone\downloads` (checked in Minecraft and again in the helper: a path whose
  parent isn't that folder is refused). The Low helper can't write to `mods` anyway.
- Every finished download gets the Mark of the Web (`:Zone.Identifier`, `ZoneId=3`, `HostUrl=`), so SmartScreen and
  Office apply, also for `.exe`/`.jar`. Nothing is ever opened or run automatically; "Open downloads folder" only
  opens the folder.
- `safeFileName` also strips trailing dots/spaces and prefixes device names including `con .txt`, `COM¹`, `nul...`.
- JCEF 152 never reports a finished download as complete (last update: inProgress=false, complete=false, sizes 0;
  logged in the helper while chasing a missing Mark of the Web). The helper now treats "stopped, not cancelled, file at
  the path CEF reported" as complete.

### 5. Telling the player

- First-use screen (safety text first, buttons always in view): "Safety: pages can't change your files, game or mods
  (Windows Low integrity). They could still read your files: Chromium's own sandbox isn't available here. Sign in to
  important accounts (bank, email, Microsoft) in your system browser." The text follows the real mode (OFF after the
  player's choice; "no extra protection" on other systems).
- The browser menu shows the protection read from the running helper: "Protection: Low integrity (checked)".
- Sign-in pages (a password field, or addresses like `login.`, `accounts.`, `/signin`) keep a bar with
  "Open in system browser" at the bottom of the page.

### 6. Chromium switches

Set by CraftPhone: `--renderer-process-limit=4` (memory cap), `--disable-features=Translate,MediaRouter` (no translate
prompts or casting UI), `--js-flags=--max-old-space-size=512` (V8 heap cap per renderer), `--user-agent=<phone UA>`
(mobile layout), `--user-data-dir=<run-hash>\profile` (from the cache path), `--log-severity=warning`.
Added by JCEF/CEF (seen on the real command lines read from the processes during the game test):
`--no-sandbox` (JCEF forces it, see 1), `--service-sandbox-type=none` (utility processes, same reason),
`--libcef-path`, `--lang=en-US`, `--no-pre-read-main-dll`, `--start-stack-profiler`, `--device-scale-factor=2`
(Windows display scaling), `--num-raster-threads=4`, `--enable-main-frame-before-activation`,
`--video-capture-use-gpu-memory-buffer`, `--gpu-preferences=...`, plus Chromium's internal plumbing
(`--type`, `--utility-sub-type`, `--renderer-client-id`, `--field-trial-handle`, `--metrics-shmem-handle`,
`--mojo-platform-channel-handle`, `--enable-logging=handle`, `--log-file=<handle>`, `--trace-process-track-uuid`,
`--pseudonymization-salt-handle`, `--variations-seed-version`, `--launch-time-ticks`, `/prefetch:N`).
Not passed: `--disable-web-security`, autoplay overrides, `--disable-gpu`, `--single-process`.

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
will download, how big and where and which protection is on, and only then CraftPhone downloads Chromium from Maven
Central and checks its SHA-256:
**171 MB download (Windows x64), 372 MB unpacked**, into a short per-user folder shared by all instances:
`%LOCALAPPDATA%\CraftPhone\browser\jcef-152.0.6` (macOS `~/Library/Application Support/CraftPhone/browser`,
Linux `$XDG_DATA_HOME/craftphone/browser`; but only Windows x64 has a pinned package). Cookies/cache:
`...\browser\run-<hash of game folder>\profile` (older `profile-<hash>` folders from earlier builds are no longer used).
A short path is required: from the long test folder Chromium's `chrome_elf.dll` failed to load ("filename too long"),
and the cache folder could not be created. "Use system browser instead" in the menu turns it off again.

Binaries and licences: Chromium is **not** in the repository or the mod jar; it is downloaded by the player's
client from Maven Central (`me.friwi:jcef-natives-windows-amd64`, built by the jcefbuild project from CEF's
sources). Redistribution of those binaries by CraftPhone is therefore not happening; the folder carries Chromium's
and CEF's licence files. No profile, download or Chromium file is committed.

## Files

- `client-mod/src/browserHost/java/dev/craftphone/browserhost/` `BrowserHost` (helper main, protocol, handlers, `--install-only`, `--low`), `LowIntegrity` (lowers its own token), `FrameSink` (shared frame), `Keys` (GLFW to AWT codes, scancodes); `org/cef/browser/CraftOsrBrowser` (window-less browser).
- `client-mod/src/main/java/dev/craftphone/browser/` `BrowserEngine` (helper process, verified install, Low labels, protection state, tabs, idle release, crash handling), `ChromiumPackage` (pinned SHA-256 download), `WinSecurity` (icacls labels, integrity of a process, Mark of the Web), `PageView` (texture + input), `BrowserUi` (in-phone browser UI), `BrowserFullScreen`, `BrowserHooks` (tick, world exit, game exit), `WebTab`, `WebPolicy` (pure rules).
- Changed: `apps/BrowserApp` (consent, embedded mode, fallback), `apps/WebLauncherApp` (open inside), `CraftPhoneClient` (one line), `voice/PushToTalk` (one line), `build.gradle` (helper source set, `-PbrowserTest`).
- Tests: `src/test/.../browser/WebPolicyTest` (8 tests), `src/gametest/.../BrowserCheck`.

## Tests and real results

Unit: `WebPolicyTest` 8/8 (page size, coordinate mapping, scheme allow-list, Google sign-in rule, download names incl.
trailing dots/spaces and `con .txt`, downloads never inside `mods`).

Game test `./gradlew runClientGameTest -PgametestOnly=browser` (or full run with `-PbrowserTest`), real Minecraft
window, real mouse/keyboard input through Fabric's test input, local page served by the test on 127.0.0.1:18107.
Final run after the hardening (main 4e80b2e already merged; `./gradlew test runClientGameTest -PbrowserTest`):
**352/352 game-test checks passed, 76 of them browser checks**; client unit tests 125 run, 0 failed, 1 skipped
(pre-existing); backend tests 33/33. The live-backend and two-client game checks were skipped (no `-PtestBackend`).
One cosmetic commit came after it (state screens keep their buttons in view); the browser-only game test was run
again after it: 76/76 browser checks passed, and its screenshots show the buttons in view. Actual browser output, abridged:

```
PASS tampered Chromium package rejected: ChecksumMismatch: The Chromium download failed its SHA-256 check (got 3850430f92a4a5b0...). It was deleted.
PASS the error names the SHA-256 check; the tampered file was deleted and nothing was unpacked; the system browser is offered
PASS first-use screen asks before downloading, buttons in view
PASS first-use screen states the active protection: Safety: pages can't change your files, game or mods (Windows Low integrity)...
[first install in an earlier run: Chromium downloaded, SHA-256 verified and unpacked; helper ready after 22 327 ms]
PASS Chromium helper started (JCEF Version = 152.0.6.359 CEF Version = 152.0.6 Chromium Version = 152.0.7977.83)
integrity: Minecraft S-1-16-8192, helper S-1-16-4096
PASS helper JVM runs at Low integrity (S-1-16-4096)
  pid 65940 gpu-process integrity S-1-16-4096
  pid 67268 utility integrity S-1-16-4096       (network service)
  pid 48860 utility integrity S-1-16-4096       (storage service)
  pid 80780 renderer integrity S-1-16-4096
  pid 47208 renderer integrity S-1-16-4096
PASS every Chromium process (5) runs at Low integrity
PASS helper writing into the home folder: denied / game folder: denied / mods folder: denied
PASS helper writing into the downloads folder: written / browser work folder: written
WebGL renderer at Low integrity: ANGLE (NVIDIA, NVIDIA GeForce RTX 4080 SUPER ... Direct3D11 ...)
PASS GPU/WebGL works at Low integrity
PASS browser menu shows the checked protection: Protection: Low integrity (checked)
PASS mouse click on mapped coordinates runs page JavaScript; Web Audio "running" (440 Hz beep through the speakers)
PASS typed Unicode text incl. emoji reaches the page; emoji title intact; one Backspace deletes the emoji
PASS mouse drag selects page text; mouse wheel scrolls the page (scrollY 499)
HTML5 video + codec support: {"time":0.61,"w":160,"h264":false,"aac":false,"vp9":true,"av1":true,"opus":true}
permission requests (geolocation, microphone, notifications): ["no answer","denied:NotAllowedError","no answer"]
PASS file:// navigation blocked
PASS download asks for confirmation / saved under craftphone/downloads with a safe name / complete (100000 bytes)
PASS downloaded file carries the Mark of the Web ([ZoneTransfer] ZoneId=3 HostUrl=http://127.0.0.1:18107/file)
PASS second download asks for confirmation; a download aimed at the mods folder is refused
PASS sign-in page shows the system-browser button
PASS https://example.com loads over HTTPS; page is a secure context
PASS private tab does not see normal cookies; adds no history; normal browsing is in history
PASS YouTube launcher opens inside the phone   -> https://m.youtube.com/
YouTube video element: {"time":11.88,"paused":false,"w":320,"h":240,"muted":true,"q":183}   (watch?v=jNQXAC9IVRw)
FPS with YouTube open in the phone: 57; phone home screen (tabs still alive): 57
PASS full screen opens; Esc returns to the phone
PASS killed renderer reported (TS_PROCESS_WAS_KILLED); helper still running; page reloads in a new renderer
PASS helper death detected; no Chromium processes left after the helper died; Restart; tab restored
Chromium processes: before 0, while browsing +5, after stop +0
PASS no Chromium or helper process leaks after close; world exit stops the helper; none left after world exit
PASS a protection failure stops the start; player chose "Run unprotected"; browser runs after the explicit choice
PASS and then really runs at Medium (normal) integrity; browser menu says protection is off: Protection: OFF (your choice)
PASS broken Chromium install fails cleanly (UnsatisfiedLinkError ... chrome_elf.dll); failure screen offers the system browser
```

After the game process exited, `tasklist /FI "IMAGENAME eq jcef_helper.exe"` reported no processes.
Screenshots (looked at): tampered-package error, first-use safety notice (buttons in view, text scrolls),
protection-failed choice, sign-in bar, local page in the phone, typed text, download card, example.com, private tab, m.youtube.com
home, "Me at the zoo" playing in the phone, full screen, page-crashed state, browser-stopped state, page on the
held 3D phone in a world, start-failure state.

Sites tested: local test page, https://example.com, https://m.youtube.com (home and a video page).
FPS: measured on the title screen, where Minecraft caps menus at 60 FPS: 59-60 with YouTube open vs 58-59 on the
phone's home screen (three runs). So a page does not pull the game below that cap on this machine;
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
- Not tested: the real lowering failure (simulated by a test switch; Windows has refused nothing on this machine),
  icacls being unavailable, Windows Home vs Pro differences, a Low process reading the clipboard or screen.
- JCEF prints "Exception in thread AWT-EventQueue-0" a few times into host.log without a stack trace (JNI
  `ExceptionDescribe` from CEF callbacks on the AWT thread); it was already there before the hardening and nothing
  visible breaks, but its cause was not found.
- Downloads: "complete" is inferred (see Protection 4); a download that stops for another reason while its final file
  exists would also count as complete.

## Integration review (2026-12-23)
Fixed after the hardening: `icacls /T` followed a junction that a hacked page could plant in the downloads folder and unlocked files behind it (`WinSecurityTest` fails on the old code); a swapped temp folder is refused; malformed helper events cannot crash the game; private-tab downloads carry no address; helper jars are compared by content, not size; emoji typed quickly overtook letters (now `Input.insertText`; the game test types 200 mixed characters). Full game test before the emoji and wording changes: 352 of 352 with `-PbrowserTest`. After them: 77 of 77 browser checks, 126 unit tests (1 skipped).
