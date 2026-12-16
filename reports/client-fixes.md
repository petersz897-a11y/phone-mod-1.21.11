# Client fixes (stream-client)

Eight items: the phone no longer uses the hotbar, a responsive home screen, drag-and-drop home editing, a real
multi-line Notes editor, push-to-talk with any screen open, game-audio ducking during calls, OS-backed storage
for the refresh token, and live UI tests for the Gifts app. All results below are from real runs on this PC
(Windows 11, Minecraft 1.21.11, Fabric). The live variant used a local backend on port 18102.

## Test results (final run, after merging main with the live screen and video calls)
| Suite | Command | Result |
|---|---|---|
| Unit tests | `./gradlew test` | 88 tests, 0 failures, 1 skipped (main's opt-in real-camera test) |
| Game test | `./gradlew runClientGameTest` | ALL CHECKS PASSED, 226 checks |
| Live game test | `./gradlew runClientGameTest -PtestBackend=http://localhost:18102` | ALL CHECKS PASSED, 361 checks, including the two-client and video-call tests from main |

Screenshots are in `client-mod/build/run/clientGameTest/screenshots` (names below).

---

## 1. The phone no longer takes up the hotbar
**Root cause.** The cosmetic phone was drawn in place of the main-hand item. `HeldPhoneController.tick` put the
phone away whenever the selected hotbar slot changed, and right-click with the phone out always opened it, so
the selected item could not be used. Holding the optional companion item also put the phone away when you
switched off it.

**Fix.**
- By default the phone is held in the **off hand** (opposite the main arm). The selected hotbar item stays in the
  main hand, visible and usable.
- Switching slots (scroll wheel, number keys) never puts the phone away or interacts with it. The slot-change
  logic is gone.
- Right-click opens the phone only when the main hand is empty. With an item in the main hand, right-click (and
  left-click, if "Left-click also opens" is on) goes to that item. G (interact) and M always open the phone.
  The on-screen prompt then offers only the key.
- The companion item is now only a shortcut. Selecting it takes the phone out. Deselecting or dropping it leaves
  the phone in the off hand. It was also changed to fire only on the moment you select it, which fixes a bug
  where H could not put the phone away while you held the item.
- Third person matches: `ArmedEntityRenderStateMixin` hides whatever item the phone hand holds (for example a
  torch in the off hand), and the arm pose follows that hand. Other players' phones (reported by the companion
  or the backend) are drawn in their off hand too, because those reports do not say which hand.

**Files.** `hold/HeldPhoneController.java`, `mixin/ArmedEntityRenderStateMixin.java` (new),
`render/PhoneFeatureRenderer.java`, `os/Settings.java`, `apps/PhoneSettingsSection.java`, `craftphone.mixins.json`.

**New setting.** `phoneInMainHand` (default false), under Settings > Physical phone > In your hand: Main hand /
Off hand. It replaces `heldInOffHand`, so a stored old value is ignored and everyone starts on the off hand.

**Tests (real world, `PhysicalPhoneCheck`).** All passed:
- The phone is held in the off hand with a torch selected.
- Number key 2 and the scroll wheel change slots while the phone stays out.
- Right-click with cobblestone places a block (16 -> 15) and does not open the phone.
- G and M open the phone with an item in the main hand. Right-click with an empty main hand opens it.
- The main-hand setting works.
- The companion item takes the phone out, and losing the item keeps the phone out.
- The existing chat, dimension, death and respawn checks still pass.

Screenshots: `craftphone-27-offhand-with-hotbar-item`, `craftphone-28-third-person-offhand-with-item`.

**Limits.** Remote players' phones are always drawn in the off hand. Holding the phone in the off hand covers a
shield or torch held there. Right-clicking with an empty main hand while holding a shield opens the phone instead
of raising the shield.

## 2. Responsive home screen
**Root cause.** The grid had a fixed 4 columns, 28 px icons and a 44 px clock above the grid. On the smallest
phone (854x480, GUI scale 2) only two rows fitted, and labels were cut with a ".".

**Fix.** `ui/HomeLayout` (pure, unit-tested) is a density system:
- Columns come from the width (cells at least 34 GUI px, 3 to 6 columns). The icon size (18 to 30 GUI px) is
  then chosen to fit up to four rows without dropping below 18 px. At GUI scale 2, 18 px is 36 screen pixels.
- The clock is now a widget row inside the grid (see item 3).
- Pages are swiped, chosen with the wheel or the dots, or followed with the arrow keys. **All** (top right) opens
  a scrolling, alphabetical list of every app with its full name.
- Labels use two lines. A word that is too long is hyphenated, leaving at least three letters for the second
  line. A name that still does not fit is shortened with "..." and shown in full in a tooltip on hover or
  keyboard selection. Dock icons, which have no labels, show a tooltip too.
- Arrow keys select an icon and Enter opens it. No app is ever hidden.

**Files.** `ui/HomeLayout.java` (new), `ui/HomeScreen.java` (rewritten), test `ui/HomeLayoutTest`.

**Tests.**
- Unit tests check density over a 23x24 range of sizes (minimum icon size, columns and rows fit, room for two
  label lines), label wrapping, and placement.
- The game test (`HomeScreenCheck`) runs 5 window sizes x 3 GUI scales: 854x480, 1280x720, 1920x1080,
  2560x1440 and 3840x2160, each at auto, 2 and 3 (a scale is clamped when it does not fit). It uses
  `TestInput.resizeWindow` and `options.getGuiScale()`. For each one it takes a screenshot, checks that rows fit,
  that icons are at least 18 px and that there are at least 3 rows when they fit, and walks every page with the
  wheel. It checks that all 24 apps are reachable and that every cut label shows its full name on hover.
  All 15 configurations passed.
- Measured layouts:

| Window, GUI scale | Grid | Icon size | Pages |
|---|---|---|---|
| 854x480 at 2 (also 1280x720 and 2560x1440 at auto, 3840x2160 at auto 9) | 3x3 | 20 GUI px | 3 |
| 1920x1080 at auto 4 | 3x4 | 18 GUI px | 2 |
| Any size at GUI 2, and larger sizes at 3 | 4x4 | 26 GUI px | 2 |

  The old layout had 2 rows at 854x480. Screenshots: `craftphone-40-home-<size>-scale-<n>`.

**Limits.** The phone frame itself is still capped at the window height minus 16 px. At auto GUI scale the phone is
always about 224 GUI px tall, so large windows at auto scale get the compact 3x3 layout. Labels use 0.75-scale
text, which is not pixel-aligned at every GUI scale.

## 3. Drag-and-drop editing
**Root cause.** Not built before: only "Move earlier/later" and the dock in a right-click menu. Clicks were also
handled on press, so any press launched the app.

**Fix.**
- **Edit mode** starts with a long-press (450 ms) or right-click > Edit home screen. Icons wiggle, a hint is
  shown, and Done (or a tap on empty space, or Escape) ends it.
- **Dragging uses the real mouse** (hold, move, release) through new `Ui` pointer capture: press, drag and
  release go to the item that was pressed. `PhoneDisplay` and `PhoneScreen` now forward mouse releases.
- **Reorder:** the item takes the slot under the mouse and the others move along. The grid only reflows after the
  mouse rests for 180 ms, so passing over icons does not shuffle them. The decision is made against what was
  drawn last frame, so the drop always matches what is under the mouse.
- **Between pages:** hold at the left or right edge for 550 ms. An empty page is offered at the end.
- **Dock:** drag in or out. A full dock refuses with a red highlight, and widgets and folders are not allowed in.
- **Folders:** drop an app on the centre of another app (highlight ring) to make a folder, or onto a folder to
  add it. A folder opens with a click and has a rename field. Drag an app out of the open folder to take it out.
  A folder left with one app turns back into that app.
- **Clock widget:** a full-width row that can be moved like an icon.
- **Feedback:** a shadow under the lifted icon, a gap where it will land, a ring on a folder target, red for an
  invalid drop, an edge bar while the page is about to turn, and position animation (instant with reduced motion).
- **No accidental launches:** an app opens only on a short click released over it, never after a long-press, a
  move or a drag.
- **Keyboard and right-click alternatives:** Move earlier/later, Add to/Remove from dock, Remove from folder,
  Edit home screen. In edit mode, Shift+arrows move the selected item.
- **Saved** in settings.json: `homeItems`, `folders`, `folderNames`, `dock`. `HomeLayout.Model.normalise` repairs
  stale or hand-edited data (unknown apps dropped, new apps added, duplicates removed, single-app folders
  dissolved). Settings > General > Reset home screen layout clears it.

**Files.** `ui/HomeScreen.java`, `ui/HomeLayout.java`, `ui/Ui.java` (pointer capture, `onPointer`, `release`),
`ui/PhoneDisplay.java` (forwards release and double-click), `ui/PhoneScreen.java` (`mouseReleased`),
`os/Settings.java`, `apps/SettingsApp.java`.

**Tests.**
- Unit tests: reorder, dock (including full-dock refusal), folder create/add/remove/dissolve/rename, and a
  2000-step random edit run that checks every app stays reachable exactly once.
- The game test does real mouse drags (`holdMouse`, `moveCursor`, `releaseMouse`). All passed:
  - a long-press enters edit mode and launches nothing;
  - an app dropped into another app's place reorders;
  - dropping on an app makes a folder, which opens and is renamed to "Tools" by typing;
  - Settings is dragged out of the dock onto the grid;
  - an app is dragged out of the folder into the dock, and the folder dissolves;
  - the clock widget is moved;
  - holding at the edge turns the page and drops the app there;
  - right-click > Move later works;
  - settings.json on disk equals the layout in memory, and a fresh home screen shows the saved order;
  - a short click still opens the app.

  Screenshots: `craftphone-41-home-dragging`, `-42-home-folder`, `-43-home-folder-open`, `-44-home-page-2`.

**Limits.** Pages are cut from one ordered list, so a page break moves when the density changes (a different
window size shows the same order with different page boundaries). Folders cannot be nested and widgets cannot go
into folders. Only the clock widget exists.

## 4. Notes multi-line editor
**Root cause.** Notes used the single `TextInput`, which always typed at the end and drew only the last lines.
There was no caret placement, selection, scrolling or undo.

**Fix.**
- `ui/TextEditor` is a Minecraft-free model:
  - caret and selection anchor, soft-wrapped visual lines (cached per version and width);
  - arrows, Up/Down with a remembered column, Home/End on the visual line, Ctrl+Home/End, Ctrl+Left/Right by
    word, Page Up/Down, Shift to extend any of these, double-click selects a word;
  - Backspace and Delete, with Ctrl for whole words; Enter; select all;
  - undo/redo (200 steps; typing within 1 s is one step);
  - surrogate-pair safe (the caret never sits inside a pair, deletion and wrapping never split one), CRLF and
    tab normalisation, control characters dropped.
- `ui/TextArea` draws only the visible lines, a selection highlight, a blinking caret (solid while moving) and a
  scrollbar, and keeps the caret in view. Mouse click places the caret, Shift+click extends, drag selects (and
  scrolls past the edges), and the wheel scrolls.
- Shortcuts: Ctrl+A/C/X/V (Minecraft's clipboard), Ctrl+Z, Ctrl+Y or Ctrl+Shift+Z, Ctrl+S. Ctrl and Shift are
  read from the physical key state as well as the event, because synthetic events carry no modifier bits.
- `NotesApp` (up to 100,000 characters):
  - autosaves 1.5 s after typing stops, and saves on Ctrl+S, on leaving the editor, and synchronously when the
    app closes (the game may be quitting);
  - writes a draft (`data/notes-draft.json`) within 300 ms of each change and clears it after each save. If Notes
    opens with a newer draft, it offers Restore or Discard.
- `Ui.Focusable` lets single-line and multi-line fields share focus.

**Files.** `ui/TextEditor.java`, `ui/TextArea.java` (new), `ui/Ui.java`, `ui/TextInput.java`,
`ui/PhoneDisplay.java`, `apps/NotesApp.java`.

**Tests.**
- 17 unit tests in `TextEditorTest`, including surrogate pairs, maximum length never splitting a pair, wrapping,
  word navigation, undo grouping, cut/paste and a 2000-line document.
- The game test (`NotesEditorCheck`) runs the acceptance script with the real keyboard and mouse: three typed
  paragraphs; a mouse click in the middle and an insert there; a mouse-drag selection of a sentence; Ctrl+C;
  Delete; Ctrl+End, Enter, Ctrl+V; Down, End, Shift+Ctrl+Right; an accented word and an emoji (Left steps over
  it, Backspace removes it whole); Ctrl+Backspace; Ctrl+Z and Ctrl+Y; Ctrl+A; Ctrl+S; close; reopen. The text
  matched exactly in the editor and in notes.json. The draft was written within half a second, a fresh app
  offered to restore it, and the autosave then cleared it. All checks passed, and the system clipboard is
  restored afterwards.

  Screenshots: `craftphone-30-notes-typed`, `-31-notes-selection`, `-32-notes-reopened`.

**Limits.**
- No IME composition (CJK input methods), no bidirectional text, no rich text.
- Undo snapshots copy the whole text, which is fine up to the 100k limit.
- Other text fields (Messages and so on) still use the single-line `TextInput`.

## 5. Push-to-talk with any screen open
**Root cause.** Push-to-talk read `KeyBinding.isPressed()`. Minecraft only updates key bindings during gameplay,
so it never worked with the phone or any other screen open.

**Fix.** `voice/PushToTalk` reads the bound key's physical state every client tick: `InputUtil.isKeyPressed` on
the window handle for keys, `GLFW.glfwGetMouseButton` for mouse-button bindings.
- Two small input mixins also record press events, so a tap shorter than a tick still counts in toggle mode.
- It is ignored while a CraftPhone text field has focus, and in chat, sign editing, book editing, book signing,
  the keybinds screen, or any screen whose focused widget is a `TextFieldWidget` or `EditBoxWidget`. Optionally
  it is also ignored while other non-CraftPhone screens are open.
- Hold and toggle modes.
- The microphone state (idle, talking, muted, no microphone) is shown with a coloured dot and text in the HUD
  call indicator and as a pill on the call screen, for example "Hold V to talk" or "Talking".
- If Simple Voice Chat is installed (`FabricLoader.isModLoaded("voicechat")`), its push-to-talk binding is found
  by translation key, without a compile dependency. When it uses the same key, a warning is logged once and shown
  in Settings.

**Files.** `voice/PushToTalk.java`, `mixin/PushToTalkInputMixin.java`, `mixin/PushToTalkMouseMixin.java` (new),
`CraftPhoneClient.java`, `voice/AudioEngine.java` (`micAvailable`), `ui/CallIndicator.java`, `ui/CallScreen.java`,
`ui/PhoneDisplay.java` (`typing()`), `apps/SettingsApp.java`, `os/Settings.java`.

**New settings.** `pushToTalkMode` (`hold` | `toggle`) and `pushToTalkInOtherScreens` (default true), under
Settings > Calls & audio.

**Tests.**
- Unit tests: the hold/toggle latch (including short taps), microphone states, and Simple Voice Chat name matching.
- The live game test (`PushToTalkCheck`) runs in a real call with the 440 Hz test tone, not the microphone. With
  push-to-talk bound to V, all checks passed:
  - key up: nothing is sent;
  - V held with the phone open: transmitting, and the friend received 24 packets in 0.5 s;
  - release: stops within 2 ticks, and nothing is sent after it;
  - the same with the phone closed (24 packets);
  - ignored while the phone's search field has focus and on the Direct Connect screen (focused vanilla field);
  - works on the Options screen, and is blocked there with the option off;
  - toggle mode turns on and off;
  - muted: nothing is sent and the state shows "muted".

  Screenshots: `craftphone-50-ptt-talking-phone-open`, `craftphone-51-ptt-hud-talking`. The second was taken on
  the title screen, so the HUD indicator is not visible in it.

**Limits.**
- The Simple Voice Chat key name is matched by pattern (`push_to_talk`), because the mod's exact id could not be
  confirmed. It was not tested with Simple Voice Chat installed.
- Key bindings set to scancodes are not polled, only key codes and mouse buttons.
- Push-to-talk was not tried with the real microphone. The user allowed it, but the deterministic test source
  covers the logic.

## 6. Lowering game sounds during calls
**Root cause.** Not built before.

**Fix.**
- `mixin/SoundSystemMixin` multiplies the result of `SoundSystem#getAdjustedVolume(float, SoundCategory)` (sound
  volume x the player's option x vanilla fades) by a runtime multiplier from `voice/GameAudioDucker`. The
  `GameOptions` values are never written.
- While the multiplier changes, `SoundManager.refreshSoundVolumes(MASTER)` re-applies it to sounds already
  playing.
- `voice/DuckRamp` (pure) ramps a level linearly at the chosen speed, and the multiplier eases it with smoothstep.
- Ducking is on while the call is live with audio (`IN_CALL` and the engine running). It ramps back when the call
  ends, including a hang-up by the other side, a dropped connection, or sign-out. Because nothing is persisted,
  world changes, audio device reloads and quitting cannot leave volumes lowered. On quit it also resets at once.
- Default levels: music and jukebox -80%, weather and ambient -70%, blocks, friendly mobs and players -50%,
  hostile mobs -40%. Voice (other voice chat) and UI (the phone's own sounds and ringtone) are not lowered.

**Files.** `voice/DuckRamp.java`, `voice/GameAudioDucker.java`, `mixin/SoundSystemMixin.java`,
`mixin/SoundSystemAccessor.java`, `mixin/SoundManagerAccessor.java` (the accessors are used by tests),
`apps/DuckingSection.java`, `apps/SettingsApp.java`, `os/Settings.java`, `CraftPhoneClient.java`.

**New settings** (Settings > Calls & audio > Game sounds during calls):
- `duckGameAudio` (on by default);
- `duckIntensity` (100%);
- `duckSpeedMs` (fast 150 / normal 400 / slow 1000);
- `duckLevels`, a per-category percentage, plus a reset button.

**Tests.**
- Unit tests: the ramp rate and clamping, the multiplier from intensity and level, and that the smoothstep is
  monotonic.
- The live game test (`DuckingCheck`) reads the sound system's real volume calculation through an invoker during
  a real call. All checks passed:
  - fully ducked: ambient applied at 0.3 (option 1.0, -70%) and music at 0.16 (option 0.8, -80%); UI stays 1.0;
  - every `GameOptions` sound value is unchanged;
  - turning ducking off and on mid-call ramps smoothly both ways, with 7 intermediate ticks each way at the
    400 ms default;
  - the player sets ambient to 50% mid-call: the option stays 0.5 and 0.15 is applied;
  - after the friend hangs up, every category is back at exactly the player's volume, the mid-call change is kept,
    and the options are identical to before.

**Limits.**
- Volume steps happen once per client tick (20 per second) while ramping.
- Not checked by ear on the speakers, although the user allowed playing sound aloud.
- The Voice category is never lowered by default, so other voice-chat mods are unaffected.

## 7. Refresh token in the OS credential store
**Root cause.** `BackendClient` saved the refresh token in plain text in `config/craftphone/data/account.json`.

**Fix.**
- `net/CredentialStore` has three implementations:
  - **Windows:** Credential Manager through JNA, which ships with Minecraft. Our own `Advapi32` interface:
    `CredWriteW`, `CredReadW`, `CredDeleteW` and `CredFree`, generic credentials with local-machine persistence.
    The native blob is cleared after writing.
  - **macOS:** Keychain through `security`. The add command is fed on stdin in `security -i` mode, so the secret
    never appears in a process argument list.
  - **Linux:** Secret Service through `secret-tool store`, which reads the secret from stdin.

  All three use argument arrays and no shell, and the tools' stderr is discarded.
- `net/TokenVault` counts a token as saved only when it reads back identically. Otherwise it deletes anything
  half-written and keeps the token in memory only. The Account app then says the session will end when Minecraft
  closes, and why.
- The target is `CraftPhone/<server>/<hash of the game folder>`, one per server and game instance, just as
  account.json was. This keeps two game instances on one PC apart; the two-client test needs that.
- **Migration:**
  1. A token in an old account.json is used once to refresh.
  2. The server rotates it, and the new token goes into the store with a read-back check.
  3. Only then is account.json rewritten without the token.

  A network failure leaves the old file untouched, so it is retried next start. A 401 clears it. If no store
  works, the file is still cleared, because the old token is invalid after rotation; the session is then
  memory-only.
- account.json now holds only the public profile.
- Also fixed: when a refresh is rejected (session revoked or expired), the client signs out with "Session expired.
  Sign in again." instead of failing every request.
- Tokens are never logged; log lines carry only exception class names.

**Files.** `net/CredentialStore.java`, `net/WindowsCredentialStore.java`, `net/CommandCredentialStore.java`,
`net/TokenVault.java` (new), `net/BackendClient.java`, `apps/AccountApp.java`.

**Tests.**
- Unit tests with a fake store: save with read-back, a mismatch (nothing left behind), write refused or no store
  (memory only, with a reason), and clear. Through the real `BackendClient`:
  - an old account.json token signs in and stays in the file until accepted, then moves to the store; the file
    keeps the profile and no token, and a new client resumes from the store;
  - with a failing store, no token is on disk and the session is gone after a restart;
  - sign-out empties the store.
- Command stores with a fake runner check that the secret is on stdin and never an argument, and that unsafe
  secrets are refused.
- **A real Windows Credential Manager round trip** passed: write, read, overwrite, vault check and delete under a
  random `CraftPhone-unit-test/<uuid>` target that is always deleted.
- Live game test: after registering, account.json holds the profile and no token; the token is in the store with
  a verified read-back; a fresh client resumes the session from it; sign-out removes it. All passed.

**Limits.** The macOS and Linux paths are unit-tested with a fake runner only; there is no Mac or Linux machine
here. On Linux without a running Secret Service, sessions are memory-only (by design).

## 8. Gifts app UI tests (live backend)
**Bugs found and fixed.**
- A gift received while the app was open did not refresh the inventory or history. The app now listens for
  `gift.received`, and for `friend.*` events to refresh the friends list.
- Send stayed clickable while a request was in flight. It now reads "Sending..." and has no action.
- The idempotency key was kept after any failure, even if the user then changed the recipient, gift or message.
  It is now tied to the recipient, gift and message: a retry of the same send reuses the key, and a changed send
  gets a new one.
- When the catalogue failed to load, "Loading gifts..." showed forever. It now shows "Couldn't load gifts" with
  the error and a Retry button.
- A recipient chosen from a profile who was not in the friends list was invisible on the send screen, so the gift
  went to a hidden person. That recipient is now shown and can be cleared.
- The signed-out screen did not say why. It now shows the reason (for example "Session expired") and has an
  Open Account button.
- A revoked or expired session failed forever. It now signs out cleanly (see item 7).

**Files.** `apps/GiftsApp.java`, `net/BackendClient.java`, `gametest/GiftsCheck.java` (new),
`gametest/LiveBackendCheck.java`.

**Tests.** The live game test (`GiftsCheck`) clicks real buttons through `TwoClients.click` and `Ui.mark` markers,
with the friend acting over HTTP. All checks passed:
- the catalogue and inventory load;
- the rose is picked by clicking, the friend is picked as recipient, and the message is typed;
- after Send: "Gift sent!" only after the server confirmed, the friend received exactly one rose, the inventory
  went 5 -> 4, and the History tab lists it with its message;
- receiving: the friend sends a heart; it arrives as a notification and the open app's hearts go 3 -> 4 live;
- three fast clicks sent exactly one star;
- a server that accepts but never answers: the button reads "Sending..." and is not clickable, three more clicks
  made no new request (1 connection), and when the connection dropped an error was shown, not success;
- server unreachable: "Couldn't load gifts" with Retry, and Retry recovers; a send fails with "Cannot reach the
  CraftPhone server"; the retry reuses the same idempotency key and exactly one heart is delivered;
- an unknown user (id 999999999) and a non-friend stranger: refused with "You can only send gifts to friends",
  no success, inventory unchanged;
- blocked by the recipient: refused and nothing sent;
- rate limit (20 sends a minute, used up by 20 requests through the client): "Too many requests. Slow down and
  try again shortly.", no success;
- session revoked on the server: the next send signs the phone out with "Session expired. Sign in again.", no
  success, and the sign-in screen gives the reason.

Screenshots: `craftphone-60` to `craftphone-67`.

**Limits.** Errors are shown as the server's own message text. Gift sending animations are not checked.

---

## Merges
- **main with the live screen (3469369).** Conflicts in `Ui`, `HomeScreen` and `PhoneScreen`. `PhoneDisplay`
  stays the single place for phone content and input. It now also forwards releases, double-clicks and Shift, and
  routes keys to any `Ui.Focusable`. `Ui` keeps the `publish` flag and `mark()`, and `HomeScreen` marks every app
  icon as `app:<id>` (LiveScreenCheck uses that).
- **main with video calls (038f537).** Merged without conflicts.

## Final runs (after both merges, 2026-12-17)
- `./gradlew test`: 88 tests, 0 failures, 1 skipped (main's opt-in `RealCameraTest`).
- `./gradlew runClientGameTest`: `RESULT: ALL CHECKS PASSED`, 226 PASS lines.
- `./gradlew runClientGameTest -PtestBackend=http://localhost:18102`: `RESULT: ALL CHECKS PASSED`, 361 PASS lines,
  backend jar rebuilt from this branch. Main's video-call test reports its real-camera phase as BLOCKED ("could
  not be opened: Start video capture" for both webcams on this PC). That is main's own expected result, not a
  failure.
- One live run failed "B answered A's video call" because the backend on 18102 had been built before main's
  video-call backend changes. After rebuilding the jar, the live run passed.
- The backend started for these runs was stopped afterwards.
