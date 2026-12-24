# Display polish: readable in the hand, world in view, smooth

Branch `stream-polish`, merged with main `bbf3c33`.

## What changed
- **Readable in the hand.** The phone's canvas is 144x304 units instead of 180x380, so everything on it is larger; textures
  are 288x608, 432x912 or 576x1216 (default). The held phone fills about 62% of the view height, nearly upright, near
  the window's edge and clear of the hotbar in any window shape (`HeldPhoneRenderer.restX`).
- **World in view.** The raised phone fits between hearts and the top edge (`LiveScreenPolicy.raisedFrame`); the flat phone
  barely dims the game; the full-screen video call keeps a margin. Chat moves beside the phone, smaller if it must
  (`LiveScreenPolicy.chatBeside`), except while typing in chat.
- **Smooth edges.** `PhoneLayer` draws the first-person phone at 2x2 samples per pixel into its own transparent texture and lays
  it over the frame before the HUD. Setting "Smooth edges"; on an exception it falls back to drawing in the hand pass.
- **Smooth text and shapes.** `PhoneFont`: Roboto Medium (Apache 2.0) and a symbol subset of DejaVu Sans (renamed as its
  licence asks); licences in `src/main/resources/licenses`. Our glyph atlases are sampled linearly, Minecraft's are not
  touched. Rounded shapes come from one filtered disc texture. New symbols must be added to `symbols.ttf`, or they show in
  Minecraft's pixel font.
- **Animations.** `Ui.ease/glide` are time based: page changes, shade, home pages, switches, scrolling. Instant with reduced
  motion. The live screen refreshes every frame while something moves. Taking out and opening no longer skip their last step.
- **Recording.** The camera self-view mask follows the animated position (`Rect.transformed`).
- **Labels.** `Ui.fit` makes a tab, button, title, hint or line up to 35% smaller before it is shortened with dots; it replaced
  the plain trim in the apps. The encryption line in video calls wraps and is never shortened (it can say that a safety number
  changed). The recording banner sits beside a raised phone, not over its status bar. Dock icons no longer touch.
- **Flat phone.** `Gfx.roundOff` rounds the corners of whatever page is shown.

## Bugs the full test found
- A click in the note editor could land one letter off on long lines (letter widths are fractional now). Fixed in `TextEditor`.
- `JsonStore.saveNow` could be overwritten by an older save still in the queue, so a note could lose its last words when the
  game quit. `stream-final` had fixed the same bug; this branch carries that version, so both merge without a conflict.
- `TokenVaultTest.signOutRemovesTheSavedToken` failed once: the test's folder was deleted while the same queue was writing. Fixed.
- A call answered at once could stay on "Calling..." for the caller: the "answered" event overtook the server's reply to
  "start call", and the older reply was applied last (`CallManager.start`). Found by the Simple Voice Chat run. In main too.

## Tests (24 December 2026, merged with main `bbf3c33`)
| Part | Commit | Result |
|---|---|---|
| Unit tests | 8e16ef6 | 218 run, 4 skipped (real camera, 3 long echo benchmarks), 0 failed |
| All offline game checks | 8e16ef6 | 279 passed, 1 failed: sound sync in recordings, see below. The run stops there; the checks after it passed in a separate run of the recording part (41 of 41) |
| In-phone browser | ec0ef8a | 78 passed, 0 failed |
| Two clients with encryption (`e2ee-test.sh`) | 8e16ef6 | 187 in the game + 22 in the script, 0 failed |
| Two clients with Simple Voice Chat (`-PwithSvc`) | ec0ef8a | 243 passed, 0 failed |
| Server restart during a call (`restart-test.sh`) | ec0ef8a | 178 in the game + 12 in the script, 0 failed |

`8e16ef6` differs from `ec0ef8a` only in the call rows and "DND" on the smallest phone.

**Open, not from this branch: sound sync in recordings.** "Game sound within one 60 fps frame" (16.7 ms) fails in most runs, on main
too. The offset is the same for every note in a recording but differs per recording: this branch 14.5, 14.7, 17.5, 20.0, 23.1, 23.2 ms;
main without this branch, on a quiet PC, 20.8, 20.0, 20.3 ms. The limit was not changed. The neighbouring check "the other program's
tone was really playing" missed its limit once (19.9 of 20 dB); the tone was not in the recording, as it should be.

*Since then:* fixed in the final version. The recorder added 15 ms on top of the spread with which Windows stamps each capture; those 15 ms
are gone ([aec.md](aec.md)). The close-up pictures of the phone models had been empty (the test moved the phone out of view); also fixed.

The check "the phone mesh costs little" failed once with six game clients running (1.37 against 0.68 ms); the same run measured
0.94 ms with the live screen on, which is more work. All other runs passed, 0.75 to 0.97 against 0.61 to 0.81 ms.

**Not tested:** Iris or other shader mods; the fallback when smooth edges fail; real webcams (`-PnoWebcam`).
**Known limits:** on a flat phone in a very small window (854x480) some long hints and names still end in dots. In a group video call
the own picture covers part of the name of the person beside it.
