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
