# 3D phone model: a real mesh instead of a box

## What changed for the player
The phone you hold is now a modelled smartphone, not a box. The same mesh is used in first person, raised, in third
person and for other players' generic phone.
- **Body**: a rounded-rectangle outline (8 segments per corner, radius per model) extruded with rounded edges. The
  back edge is a quarter circle in 3 steps and the front edge in 3 steps, all with smooth per-vertex normals so the
  edges catch the light.
- **Materials**:
  - The case pattern and colour cover the back and wrap the back edge.
  - A separate metal frame band runs around the sides. It is brushed metal, tinted from the body colour (lighter),
    with a baked highlight gradient across the band and a bright rim where it turns into the front.
  - The front glass is slightly proud (1.2 mm) with a lighter glass edge.
- **Front**: thin, even bezels. The display has the interface's exact 180:380 aspect, so it is never stretched, with
  rounded display corners and a punch-hole camera at the top centre. An earpiece slit sits in the top bezel.
- **Sides**: volume up and down on the left and power on the right, as rounded metal keys standing out of the frame.
  The bottom edge has a charging port and speaker/microphone holes.
- **Back**:
  - A raised, rounded camera module: metal surround and smoked-glass plate.
  - Two lenses (three on Rugged). Each lens is a metal barrel, a black ring, a recessed glass disc with a coated-lens
    texture and highlight, and an inner recess wall.
  - A flash and a microphone hole.
  - A small abstract brushed-metal logo (ring and dot; no real brand).
- **Models**:
  - Classic, 0.20×0.40×0.024.
  - Slim, 0.20×0.405×0.016, with narrow bezels.
  - Mini, 0.17×0.332.
  - Rugged, 0.22×0.42×0.036: bumper corners that bulge out, three lenses, screws on the back, dark rubber-tinted frame.
  - Sizes were adjusted so the bezels come out even around the display.
- **Materials are higher resolution**: 128 px procedural case patterns (plain, carbon twill, pebbled leather, grid,
  racing stripes, sparkle), brushed metal and a lens texture. All are generated at runtime, tileable, with a full mip
  chain and trilinear filtering, so they stay calm when the phone is small. No image assets.
- **Screen**: the live screen now defaults to **High (540×1140)**. The measured refresh cost is the same as Medium
  (below). The live texture already uses linear filtering. Users can still choose Low or Medium.
- **Third person**: the phone now stands upright in the raised fist with the screen facing the holder. Before, it
  stuck out of the fist pointing forward with the screen facing down. Others see the back and camera module.

## How it is built (`render/PhoneMesh`, `render/PhoneTextures`)
- `PhoneMesh.of(model)` builds the mesh once per model and caches it: float arrays (position, uv, normal) plus a
  colour per vertex, one array per material.
- Parts are generic **sweeps**: a closed rounded-rect (or circle) outline swept through a list of profile rings, each
  with an offset, a height, a normal, a colour and a material. Flat fan **caps** close the ends. Body, camera module,
  lenses, buttons, flash and punch-hole all use this.
- Each part is placed with a right-handed frame, so the counter-clockwise winding survives the transform.
- Repeating a ring gives a hard edge or a material change. Rugged bumpers are a per-outline-point weight times a
  per-ring weight.
- Materials: CASE (case texture × body colour), FRAME (brushed metal × frame tint), PLAIN (white × vertex colour),
  LENS (lens texture), MASK (display corners and punch-hole, drawn over the screen).
- All five use `entitySolid`, which is opaque. Nothing is translucent, so no part can vanish behind the body.
- `HeldPhoneRenderer.draw` sends one `submitCustom` per material, which loops over the cached arrays.
- The screen quad is unchanged: text layer, recursion guards. It now uses the mesh's display rectangle
  (`displayHalfW/H`, `screenZ`).
- `LiveScreen.recordQuad` receives exactly the corners that are drawn, so `ScreenQuad`'s mouse mapping stays
  consistent. The raised-phone click tests pass: calculator icon, `7*6` Enter = 42, and "+ New" in Notes.
- Vertex counts: Classic, Slim and Mini **4112**, Rugged **5368**. The unit test caps a model at 6000.

## Frame cost (full game test, 854×480, phone held in first person, 200 ticks each)
| Case | ms/frame `GameRenderer.render` CPU |
|---|---|
| Phone in the pocket | 0.435 |
| Held, Rugged mesh (largest), live screen off | 0.556 |
| Held, Rugged mesh, live screen on (refresh excluded) | 0.534 |

The whole held phone adds about **0.1–0.2 ms CPU per frame**: mesh submission and emission, arm and screen. The
model-only runs measured 0.19, 0.19 and 0.22 ms. Wall FPS was unchanged at about 118 in the harness.

For comparison, the old live-screen report measured 0.80 ms per frame "on" with the old box. That was a different
run on a busier machine, so it is not a strict A/B.

Live screen refresh cost:

| Resolution and rate | Refreshes | Cost per refresh |
|---|---|---|
| Medium 360×760, 30 Hz | 280 | 1.57 ms |
| High 540×1140, 30 Hz (new default) | 283 | 1.64 ms |
| High, 60 Hz requested | 509 | 1.58 ms |

High costs the same as Medium per refresh, which is why it is now the default.

Limits of these numbers:
- CPU submission time only. GPU time was not measured.
- The game-test loop paces frames itself.
- Run-to-run noise is about ±0.1 ms.

## Tests
- Unit (`PhoneMeshTest`, 5 tests):
  - Every model builds, under 6000 vertices, as whole quads, and cached.
  - **For every quad of every material, winding agrees with the stored normals**: no culled or black faces. This
    caught a real inverted-normal bug in the lens recess during development.
  - The display has the exact UI aspect. Bezels are even within 4 mm. The screen sits 0.4–2 mm above the glass.
  - Rugged corners stick out. Lenses sit on the back.
  - Textures are opaque, the mip box filter is right, and the lens corners are dark.
- Game test `PhoneModelCheck`:
  - First-person close-ups of each model and case: front, back, side and back edge, using a test-only
    `HeldPhoneRenderer.inspectYaw` turn.
  - Held and raised shots, plus third-person front and oblique views.
  - An assertion that the third-person phone is upright (up.y 0.90) and that its screen faces the holder (−0.71).
  - The frame-cost samples above.
  - `-PgametestOnly=model` runs only this check, for quick visual iteration.

Best screenshots (`client-mod/build/run/clientGameTest/screenshots/`):
- `craftphone-46-raised-classic`: raised phone, even bezels, rounded display and punch-hole.
- `craftphone-40-classic-a-front`, `craftphone-43-rugged-a-front`.
- `craftphone-40-classic-b-back`, `craftphone-41-slim-b-back` (leather), `craftphone-43-rugged-b-back` (carbon, three
  lenses, bumpers): camera modules.
- `craftphone-40-classic-c-side`: volume keys.
- `craftphone-44-case-*`.
- `craftphone-36-raised-calculator`: the live UI on the new model.

## Limits
- Lighting is Minecraft's entity diffuse lighting. There is no specular, so the metal sheen is baked into vertex
  shades and the texture. The glass has no live reflection: a translucent overlay would risk washing out the UI and
  vanishing behind the body.
- The punch-hole and rounded display corners cover a few pixels of the interface. The status bar's centre and
  corners are empty, so nothing important is hidden.
- In third person the phone is small: about 60–80 px tall in an 854×480 window at 1.6 blocks.

## Full check (merged with main 038f537, video calls; all on this machine, 2026-12-17)
| Suite | Result |
|---|---|
| Client unit tests (`./gradlew test`) | 48 tests, 0 failures, 1 skipped (opt-in real-camera test) |
| Backend tests (`./gradlew test`) | 17 tests, 0 failures |
| Client game test (`./gradlew runClientGameTest`) | 91 PASS, 0 FAIL, `RESULT: ALL CHECKS PASSED` (live backend part skipped) |
| Live variant (backend `bootJar` on H2, port 18108, `-PtestBackend=http://localhost:18108`) | client A 157 PASS, 0 FAIL, `RESULT: ALL CHECKS PASSED`; client B 31 PASS, 0 FAIL, all passed |

In the live variant, the real-camera phase reports BLOCKED (not verified). This is expected: the webcams are held at
OS level and were not touched. The synthetic 1:1 and group video calls passed.

**Fixed along the way, not caused by the model work:** `WebRtcLoopbackTest` (from the video-calls merge) failed once.
The cause was a lost offer, not load:
- A signal from a participant we had not synced yet was dropped by `MeshTransport.onSignal`.
- The impolite side then waited for an answer to an offer the polite side never saw. The library reports this as
  "Both peers sent an offer at once, and both are impolite".
- The link stayed stuck until the 15 s watchdog restarted it, just past the test's 15 s wait.

Fix: such signals are now held for up to 10 s (at most 64 per sender) and replayed when the participant is synced.
The same race can happen in real calls, when a joiner's offer overtakes the participant update. After the fix, three
reruns of the test passed with no glare errors, and so did the full suite.
