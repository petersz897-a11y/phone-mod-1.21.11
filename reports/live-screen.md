# Live screen: the real CraftPhone interface on the 3D phone

## What it does
- The phone in your hand shows the **real** interface: lock screen, home screen, every app, the call screen,
  notification shade and switcher. These are the same objects, drawn by the same code as the 2D phone. There are
  no separate 3D copies of apps.
- When you open the held phone (right-click, G, M, Left Alt, the pause-menu button), it is **raised in front of
  the camera**, about 78% of the view height and above the hotbar. You use the phone you see: an invisible input
  screen maps the mouse onto the projected 3D screen and forwards clicks, drags, scroll, keys and typed characters
  to the same display, app and `Ui` state. The crosshair is hidden while you do this.
- Settings > Physical phone > **Live screen**: on/off; resolution Low 180x380, Medium 360x760 (default) or High
  540x1140; refresh rate 10/15/30 (default)/60 per second; performance mode (adaptive, on by default); and
  "Third person shows": Blank, Lock screen, Home screen, Public app content, or Privacy-safe preview (default).
  The existing position, rotation, scale and brightness settings still apply.

## How it works in the 1.21.11 pipeline
Vanilla GUI drawing is deferred: `DrawContext` only records elements into a `GuiRenderState`, and
`GuiRenderer.render()` later prepares buffers and executes the draws into `MinecraftClient.getFramebuffer()`.
`GuiRenderer` takes the output target, the ortho projection size (`Window.getFramebufferWidth/Height /
getScaleFactor`) and the scissor scale from the main window.

The live screen (`render/LiveScreen`) owns a **second `GuiRenderState` + `GuiRenderer` pair** and a
`SimpleFramebuffer` (colour only). `mixin/GuiRendererMixin` (MixinExtras `@WrapOperation`) redirects those
three window reads, but **only for our renderer instance and only while our pass runs**. Every other
`GuiRenderer` call returns the vanilla value. So the GUI pipeline, fonts, scissor stack and text preparation run
unchanged, just aimed at our texture. The texture is registered in the `TextureManager` as a non-reloadable
`AbstractTexture` (linear filtering). The screen quad samples it through `RenderLayers.text(...)`, an unlit layer
that writes depth and is not in the translucent pass, so it cannot vanish behind the solid bezel.

Frame order (`mixin/GameRendererMixin`):
1. Frame N: world, then hand pass. The 3D phone samples the texture as it was finished at the end of frame N-1,
   and records where its screen quad lands in the window (`recordQuad`: hand projection 70°, model-view, pose).
2. Frame N's GUI pass runs untouched. When the phone is open in physical mode, `PhoneScreen` draws nothing.
3. `GameRenderer.render` TAIL: if a refresh is due, `PhoneDisplay.render()` runs into our state, the framebuffer
   is cleared, and our `GuiRenderer` executes into it.

The texture is only written between frames, after every pass that reads it, so the hand pass never sees a
half-drawn texture (no tearing). Nothing else uses our framebuffer (no framebuffer conflicts). Our pass never
draws a phone, and the phone renderer refuses the texture while `LiveScreen.isRendering()` (no recursion or
loops). A failure inside the off-screen pass is logged once, and the phone falls back to the simple painter
until it is put away. The game does not crash.

Refresh: the default is 30 Hz. With performance mode on, it halves when the smoothed frame time is above 25 ms
(below 40 FPS) and quarters above 40 ms, never going under 5 Hz. During calls the screen refreshes every frame
(video calls are calls). Input (click, key, char, scroll, drag) forces an immediate refresh.
Resolution = 180x380 GUI units × quality scale (1/2/3), so the layout is identical at every quality.

Resources: created on first use; released 2 s after the phone is put away, when the live screen is turned off,
and on resource reload (a Fabric `ResourceLoader` reloader). Calls are not affected.

### Refactor
`ui/PhoneScreen`'s content (status bar, lock/home/app/shade/switcher/nav bar/call screen, all input handling) moved
into **`ui/PhoneDisplay`**, which draws into any rectangle of any `DrawContext`. `PhoneDisplay.live()` is the one
interactive instance. `PhoneScreen` is now a thin `Screen` that either draws the flat 2D frame around the display
(live screen off, third person, F1, spectator, title screen) or, in physical mode, draws nothing and maps the mouse
through `render/ScreenQuad`. That class is a projective (homography) mapping between the unit square and the
projected quad, exact for any phone pose. Only one surface draws the live display in a frame: when the 2D screen
shows it, the texture is not refreshed with it, so hit regions never mix. Privacy views (lock or home in third
person) use a separate, non-interactive `PhoneDisplay` and never publish hit regions.

### Screen states
Off (black), waking and sleeping (brightness fade by the existing `wake` value), lock, home, app, call,
notification (a new notification lights up a sleeping held screen for 4 s and shows it on the real lock screen),
always-on clock (painter), opening (the phone rises from the hand to the raised pose), putting away. Switching apps
never shows a blank frame: the texture keeps the last complete picture until the next one is finished.

### Third-person privacy
`LiveScreenPolicy.thirdPerson(...)`:
- Blank: the screen stays off.
- Lock screen / Home screen: drawn by the real `LockScreen` / `HomeScreen` in the presentation display.
- Public app content: the live screen for clock, weather, calculator, waypoints and browser; the lock or home
  screen when locked or on home; otherwise, and always during calls, the preview.
- Privacy-safe preview (default): the existing painter with the caller's name removed.

The texture is only used when it holds exactly the content allowed for the current view, so switching to F5 never
shows a frame of private content. Other players never receive pixels: they keep the generic remote phone. With
"Blank", the companion relay is told the screen is off.

## Files
- New: `ui/PhoneDisplay.java`, `render/LiveScreen.java`, `render/LiveScreenPolicy.java`, `render/ScreenQuad.java`,
  `mixin/GuiRendererMixin.java`, `mixin/GameRendererMixin.java`, `test/.../render/LiveScreenTest.java`,
  `gametest/.../LiveScreenCheck.java`.
- Changed:
  - `ui/PhoneScreen` (thin wrapper).
  - `ui/Ui` (`publish` flag, `mark()` for test lookup of non-button areas).
  - `ui/HomeScreen` (+1 line: marks app icons).
  - `render/HeldPhoneRenderer` (raised pose, `drawOwnPhone` with the textured quad and quad recording).
  - `render/PhoneFeatureRenderer` (1 line).
  - `render/ScreenPainter` (snapshot copy helpers).
  - `hold/HeldPhoneController` (notification wake, companion privacy: small additive edits).
  - `os/Settings` (5 fields).
  - `apps/PhoneSettingsSection` (Live screen block).
  - `CraftPhoneClient` (+1 line).
  - `craftphone.mixins.json`.
  - Game tests: the `TwoClients.click` helper now uses `PhoneScreen.buttonOnScreen`, which maps onto the raised
    phone.

## Tests and results (actual runs, 854x480 window, vanilla, this machine)
- `./gradlew test`: 34 tests, 0 failures. New `LiveScreenTest` covers homography round trips (affine and
  perspective quads, degenerate quad), the adaptive rate (half below 40 FPS, quarter below 25 FPS, 5 Hz floor,
  full rate in calls), quality scales, and every third-person privacy rule.
- `./gradlew runClientGameTest`: `RESULT: ALL CHECKS PASSED`. All earlier checks still pass, including calculator
  typing, PIN unlock, notes, P/G/right-click opening, Esc/Left Alt closing, a second right-click while open,
  third-person shots and PhysicalPhoneCheck. New `LiveScreenCheck`:
  - Texture created at 360x760. Read back from the GPU: the home screen has 92 distinct colours; opening Notes
    changed 42% of the content area.
  - Lock screen before and after a notification: the card's text appears (card region changed, empty region
    unchanged; percentages are in the test log).
  - Open the held phone: physical mode is on. Real-mouse click on the Calculator icon on the 3D screen opened
    Calculator. Typing `7*6` Enter gave 42. A click beside the phone was ignored. "+ New" in Notes was clicked on
    the 3D screen, "Typed on the 3D phone" was typed and saved. Esc steps back to the hand.
  - Third person: Public + Weather uses the live texture. The Home setting with Notes open shows the home screen.
    The preview uses no live pixels.
  - Put away: texture released after 2 s.
- Live backend run (`./gradlew runClientGameTest -PtestBackend=http://localhost:18103`, backend `bootJar` on H2):
  122 PASS, 0 FAIL, `RESULT: ALL CHECKS PASSED`. This includes the two-client checks (friend request, messages
  both ways, live call). Client B: 15 PASS, all passed. "Add friend" and "Accept" are clicked through the raised
  3D phone. One earlier live run failed at "B received the message and replied": client B stopped logging for
  2.5 min right after "B notified of A's message", while two other engineers' game clients were running on this
  machine. The identical re-run passed. Treated as load-related flakiness; not reproduced.

Screenshots (in `client-mod/build/run/clientGameTest/screenshots`):
- `craftphone-30/31/32-live-*-held`: home, notes and settings in the hand.
- `craftphone-34/35-raised-*`: raised home screen.
- `craftphone-36-raised-calculator`: shows `7×6 = 42`.
- `craftphone-36b-raised-notes-typed`.
- `craftphone-08-in-world-waypoints`: raised.
- `craftphone-37/38/39-third-person-*`.
- Texture dumps: `craftphone-3x-texture-*.png`.

Inspected: text upright and not mirrored; correct aspect (letterboxed in the bezel); no z-fighting; crisp text at
Medium when raised.

### Frame cost (game test, phone held on the home screen, first person, 200 ticks each)
| Setting | Frames | GameRenderer.render CPU/frame | Refreshes | Cost per refresh | Wall FPS |
|---|---|---|---|---|---|
| Live screen off | 1174 | 0.88 ms | 0 | – | 117.4 |
| On, 30 Hz, 360x760 | 1173 | 0.80 ms | 281 | 1.79 ms | 117.2 |
| On, 60 Hz requested, 540x1140 | 1176 | 0.71 ms | 497 | 1.81 ms | 117.6 |

Final run. Four earlier runs agreed: off 0.72-0.87 ms per frame, 1.62-1.83 ms per refresh. Amortised at 30 Hz,
the refresh adds about 0.43 ms CPU per frame (281 × 1.79 ms / 1173 frames). 281 refreshes in about 10 s confirms
the 30 Hz rate; the 497 at "60 Hz" is capped by the frames the harness renders. The test asserts
that on ≤ 1.5 × off + 2 ms. Wall FPS did not change measurably in the harness. Limits of these numbers:
- The game-test loop paces frames itself, so wall FPS is not a free-running benchmark.
- CPU times measure command submission, not GPU execution time, which was not measured.
- Integrated test world, small window; run-to-run noise is about ±0.1 ms.

## Limits and known issues
- Vanilla third-person cameras show the phone from behind (front view) or hide it behind the head and arm (back
  view). Your own screen is rarely visible in F5. The privacy logic is verified by state checks; the F5 screenshots
  only show the phone in the hand.
- Hover feedback on the raised phone updates at the refresh rate (30 Hz by default). Clicks and typing refresh
  immediately.
- The raised phone is about 85 GUI units wide in an 854x480 window. Text is readable but small; larger windows
  or the High resolution help. Chat messages can overlap the bottom of the raised phone while they fade.
- Tested with vanilla rendering only (no Sodium/Iris). Shader packs that replace the GUI or hand passes are untested.
- Always-on display and the privacy-safe preview still use the small painter (`ScreenPainter`) by design: they are
  deliberately content-free views, not app imitations. Remote players' phones also still use it.
- The hand projection assumes vanilla's fixed 70° hand FOV; mods that change the hand FOV would offset the
  mouse mapping.
