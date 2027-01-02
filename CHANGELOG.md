# Changelog

## 1.6.0 - 2027-01-02
**New**
- The animal of a case now hangs from the phone: the whole animal, blocky and in 3D, on a little chain at the top left corner. The bee beats its wings, the others move too, and all of them swing when you walk or turn. Your skin hangs there as a small figure of you. The case itself is plain, in the animal's colours.
- Painted wallpapers: hills, ocean, forest, northern lights, the Nether and the End.

**Changed**
- A new look for the whole phone: home screen, lock screen, app icons, lists, buttons, pop-ups and all themes. The home screen has no dark boxes on the picture any more.
- Opening a page in an app slides it in, going back slides it out. Lists have a scroll bar that fades away.
- The calculator shows what you type in large digits.

**Fixed**
- Thin lines beside some letters and digits on the phone.

## 1.5.0 - 2027-01-02
**New**
- App Store. Eight games to download: Garden Snake, Brick Bash, Cave Bat, Dig Site, Sky Hop, Gem Match, Stack Up and Space Rocks. A game you get has its own icon on the home screen, plays without Internet and keeps your best score; remove it and it is gone. The store's list and games come from this project on GitHub, and the phone only keeps a file that is exactly the one in the list. Games run in the phone's browser, locked in: they can't go online or see your files.
- Cases, in the App Store too: Dog, Frog, Cat, Panda, Bunny, Axolotl, Bee, Creeper, Melon, Enderman, Magma, Cherry, and Your skin, which has a figure of your own Minecraft skin on its back. They are pixel art in Minecraft's style, and ears, eyes, gills, snouts and paws stand out of the phone in blocks. The older cases (Carbon, Leather, Grid, Stripes, Sparkle) are pixel art now too.

**Changed**
- Settings > Phone > Case opens the cases in the App Store, where you see them all.

## 1.4.0 - 2027-01-02
**New**
- Selfies: the Camera has a button that turns it round to show you, for photos and videos. F does the same, also while the mouse turns your view. Your own view stays as it is.
- A button with an eye in the Camera and under every web page, such as Shorts and TikTok: from then on the mouse turns your view. Right-click does the same, as before, and brings the pointer back.
- While you walk or look around, the open phone is down in the corner, where you hold it, and works there as usual; on its side too, smaller and in one hand. Stand still for a second, or bring the pointer back, and it is in front of you again.

**Fixed**
- With a shader pack, the Camera's photos and videos showed the phone and your hands.
- Minecraft 1.19 to 1.19.4: video calls showed a black picture.
- Minecraft 1.19 to 1.19.2: end-to-end encryption stopped working after signing in again or restarting the game. If encryption cannot start for a reason like this, the phone now says so.
- Minecraft 1.21.1 and older: the phone item, which a server with PhoneOS can have, could not be crafted.
- Minecraft 1.21.2 and 1.21.3: the screen of the phone in the hand was nearly black.
- Minecraft 1.21.5 and 1.21.6: on the flat phone, text shone through what was drawn over it, such as the notification shade.
- The two switches in the notification shade read "..." on the small flat phone.

## 1.3.0 - 2027-01-01
**New**
- Camera, one app for photos and videos. The phone's screen is the viewfinder; your own view stays as it is. Photos and videos show the world without hotbar, hand and phone. Zoom with the mouse wheel, turn the phone for wide pictures. Photos go to the Gallery, videos, with the game's sound, to the Recording Studio's library. In a call everyone is asked first, as with every recording. The Recording Studio stays for recording the game, the phone or a call.
- Walk, jump and turn while a video plays: in Shorts, in normal videos and in full screen. Right-click and the mouse turns your view, right-click again (or Esc) and the pointer is back; the next Esc closes the phone. In full screen it turns your view at once; a click brings the pointer.

**Fixed**
- A recording of a call that everyone allowed but that could not start no longer leaves "Recording" on the others' screens.
- The first recording froze the game for up to three seconds, because Windows takes that long to start FFmpeg, and a 4K60 recording never caught up with it. FFmpeg now starts in the background and the recording begins when it runs. 4K recordings can still stutter while another program uses the graphics card.
- After a hitch, the FPS limit during a recording stayed low until the end. It now goes up again.
- With a mod that lowers the world's resolution, such as Render Scale, the phone in the hand was small and in a corner of the window.

**Changed**
- A tap on a web page no longer stops you from walking. The movement keys belong to the page only while a text field in it is being written in. So Space jumps and no longer pauses a video; tap the video for that.

## 1.2.2 - 2026-12-31
**Fixed**
- Two hands were shown while one held the phone. The empty second hand is now out of view while the phone is out, and only comes up to hold the phone when it lies on its side. An item in your main hand stays visible beside an upright phone.
- The open phone floated without a hand. Your hand now holds it at its edge.

## 1.2.1 - 2026-12-31
**New**
- The phone swings out of your pocket with its back first, flips over to its screen and settles in your hand, while light runs over the glass. Putting it away is the same the other way round.

**Fixed**
- Taking the phone out stuttered in large windows (4K): its graphics memory was given back two seconds after putting it away and made anew each time. It now stays ready while you are in a world, and is given back when you leave it.
- After a short hitch of the game the phone jumped ahead. It now goes on from where it was.

## 1.2.0 - 2026-12-30
**New**
- Full screen videos (YouTube and other sites): the phone turns onto its side in your hand and the video fills its screen. The world, the hotbar and the hearts stay visible. Esc turns it back.
- Light runs over the glass while the phone moves.

**Changed**
- A full screen video costs about half as much time per picture as before. The browser draws only what the phone shows instead of the whole window, and its pictures reach the graphics card in small parts.
- Looking around by dragging beside the phone glides instead of jerking.
- The phone's screen is drawn finer in windows higher than 1440 pixels.
- Smoother edges: the phone in the hand is drawn with sixteen samples per pixel instead of four (four on slow computers and in very large windows).
- Opening and closing an app is softer. The window moves by pixels instead of small jumps, its icon turns into the page, and no second icon stays behind.
- Taking the phone out, raising it, lists and home pages move a little more softly.

**Fixed**
- The game froze for almost a tenth of a second when the phone was first taken out.
- The display's corners reached over the metal frame on the "Slim" phone, and a thin line showed at the corners.
- A dragged icon moved in small jumps, and names popped up over icons instead of fading in.
- When the game or a world was closed just while the browser started, that browser went on running unseen, and the phone's browser did not start again until it was ended.

## 1.1.0 - 2026-12-30
**New**
- YouTube Shorts and TikTok: the mouse wheel shows the next or the previous video.
- Apps grow out of their icon and shrink back into it. Home pages follow the mouse while you swipe.

**Changed**
- Everything on the phone moves softly: icons, buttons and rows give way when you press them, colours fade, lists glide by pixels instead of steps, folders and menus pop open, the lock screen slides away over the home screen.
- Taking the phone out, raising it and putting it away is one softer movement in which the hand turns, and the screen fades instead of stepping.
- Wallpapers have a soft glow in the accent colour. Names under icons shrink a little instead of being broken in two.
- TikTok opens in its computer version: the phone version stops after two videos without an account.

**Fixed**
- TikTok's and YouTube's "open the app" windows no longer cover the video, and turning the wheel closes TikTok's log-in window.

## 1.0.2 - 2026-12-30
**Fixed**
- Lunar Client's launcher showed no icon for PhoneOS.

## 1.0.1 - 2026-12-30
**Fixed**
- Video calls: a camera that was ready just while the connection was made stayed invisible to the other person for the whole call.
- Shaders (Iris): with a shader pack the phone in the hand was missing or in the wrong place.
- PIN: the wait after five wrong PINs ended by closing and opening the phone.

## 1.0.0 - 2026-12-29
CraftPhone OS is now **PhoneOS**. The mod id, saved data and network names stay `craftphone`, so everything keeps working.

**New**
- Games app: chess, tic-tac-toe and 2048, alone or against a friend.
- Voice goes straight between the players (WebRTC), with the server as fallback. Settings > Calls & audio can switch that off.
- Texts written offline wait encrypted and are sent by themselves. Older messages load when you scroll up. "Delivered" in all chats.
- Account > Security: password, other devices, clear this PC, delete the account.
- Account app: "Link Minecraft account" is one tap. Two linked players on the same account server see the phone in each other's hand on any Minecraft server.
- One look for tabs, symbols and empty screens; friends online on the home screen; new logo and phone item.
- `deployment/vps/setup.sh` and Docker Compose set up a public server with https and a TURN relay. A pushed tag builds the release.

**Fixed**
- Recordings with the graphics card no longer stand still or take minutes to finish ([cause](reports/recording-stall.md)).
- See [reports/audit-1.0.md](reports/audit-1.0.md).

**Changed**
- One release has the files for all Minecraft versions. They are called `PhoneOS-<version>+<Minecraft version>.jar`.
- Paper plugin: `PhoneOSServer`, folder `plugins/PhoneOS`, permissions `phoneos.use` and `phoneos.admin`. The old folder is taken over and the old permissions still count. Delete the old jar.

## 0.7.4 - 2026-12-27
**New**
- Drawn icons for all apps instead of letters and symbols.
- 12-hour clock: Settings, Appearance. It changes every time of day on the phone.

**Fixed**
- The account server on your own computer worked only after starting it by hand before every session. With `craftphone-backend.jar` in the folder `phoneOS-server` of your home folder, the phone now starts it when it needs it, and it closes with the game.
- Scrolled pages no longer run over the title above them.
- The file for Minecraft 1.21.8 has the fix for the crash with Fabric API older than 0.131.0.

## 0.7.3 - 2026-12-26
**Fixed**
- The phone no longer locks itself after a minute while a video or a video call is playing on it.

## 0.7.2 - 2026-12-26
**New**
- Also for older Minecraft versions, 1.21.10 down to 1.19, from the same source (`-Pmc=<version>`, see `client-mod/versions`). A version gets its release when it has passed its tests in the game.
- `deployment/start-server.bat` starts the server for your own computer with a double click.

**Fixed**
- `https://localhost:8080` as account server could never work, because the server on your own computer uses http. The phone now corrects the address.
- When no server is running on your computer, the phone says so.

## 0.7.1 - 2026-12-26
**New**
- Walk, jump, sneak and sprint while the phone is open. Drag with the mouse beside the phone to look around. While you type on the phone, letters are only letters.

**Better**
- The phone stays still in the hand and in front of the camera: it no longer drags behind when you turn or bobs when you walk.

**Changed**
- In a world, typing on the phone's home screen no longer starts a search (W, A, S and D walk). Click Search first.
- In a world, Space on the lock screen jumps. Unlock with a click or Enter.

**Fixed**
- Escape leaves an empty new note instead of putting the cursor straight back.

## 0.7.0 - 2026-12-26
**New**
- Text messages between the players of a Minecraft server and people on any other server: a Paper plugin (`server-plugin/`, `/phone msg`, `/phone r`), carried by your own CraftPhone backend as the relay. The other server installs nothing. Setup, rules and test plan: `deployment/relay/README.md`.
- Messages wait while the phone, the player, the Minecraft server or the relay is off. Both sides see when a message was delivered, and are told when it wasn't.
- Servers are listed with a name and a secret in the relay's `application.yml`. New accounts can need an invite code.
- On the phone: chats with a server say that its owner can read them, and one player of a server can be muted.
- The relay logs messages to and from servers (who, when, stored, delivered or refused), never their text. Migration V6.

**Better**
- Key changes that every device has are emptied after 90 days, so that log no longer grows without end.
- With the built-in H2 database, a message is on disk before it is confirmed, so a power cut can't lose the last half second.

## 0.6.0 - 2026-12-25
**New**
- YouTube, TikTok, Twitch, Discord, Google and every other site open inside the phone. Tapping the app shows the site right away; nothing opens in your normal browser or on the desktop any more.
- Pages are drawn by the Microsoft Edge (or Chrome) that is already on the PC, invisibly and with its own empty profile. Nothing has to be downloaded, and H.264 and AAC work, so TikTok and Twitch play.
- Full quality: one page pixel per screen pixel up to 4K, YouTube at 1080p in the phone and up to 4K in full screen, sound at full quality.
- Pages behave like on a phone: taps, swipes, full screen, new windows as tabs, own copy and paste, "Desktop site", and a microphone switch per site (off unless you turn it on).

**Better**
- Opening and closing the phone: one continuous movement on every frame, with no standstill in between, and it can be turned around at any moment.
- The phone's screen is sharper in windows above 1080p.

**Fixed**
- Links that want to start another program (`discord://`) are stopped before they start.
- While the phone's browser was running, the whole game jerked for about 35 ms twice a second.
- Up to 12 browser tabs instead of 6: with every online app open there was no room left for sign-in windows.
- Calls: on a shaky connection, sound packets that arrived in two pieces were lost.

## 0.5.0 - 2026-12-24
**New**
- Video calls for up to 4 people: full screen, small overlay while you play, camera choice and test, adaptive quality, statistics. Keys: N mute, B camera, hold J to hang up.
- Simple Voice Chat: when everybody in a call is on the same server with Simple Voice Chat and CraftPhone, the call's sound moves into a private group. Otherwise it stays on CraftPhone's own sound.
- Recording Studio: Minecraft, phone or video call up to 4K at 60 fps, with sound, pause, library and crash recovery (needs FFmpeg). Recording a call needs everybody's OK. F9 starts and stops, a red mark is always shown.
- Game sound in recordings without extra drivers: this game only, or everything you hear.
- In-phone browser with tabs, bookmarks, history, private mode and full screen (Windows; Chromium is downloaded once after you agree). YouTube, Twitch, TikTok, Google and Discord open in it.
- End-to-end encryption for messages, calls and video, with safety numbers. Migration V5. Older versions can neither read nor write in encrypted chats.
- The held phone is a rounded 3D model that shows the real, live phone screen, bigger and with sharper text and smooth animations.
- Home screen: fits every window size; drag and drop, folders, dock and a clock widget.
- Notes: a real editor with cursor, selection, scrolling, undo and saved drafts.
- Game sounds get quieter during calls (adjustable per category; your own volume settings are never changed).

**Better**
- Echo cancellation, noise suppression and automatic volume from WebRTC, each with a switch. The reference is everything the PC plays, so game and other sounds are removed too. The built-in canceller stays as fallback.
- Push-to-talk works with the phone or any other screen open, as hold or toggle.
- Calls survive a lost connection and, when the backend uses Redis, also a backend restart. Several backends can share calls, presence and rate limits through Redis.
- The sign-in token is kept in the Windows Credential Manager (macOS Keychain and Linux secret-tool are written but untested), not in a file.
- Groups nobody is in any more are removed. Migration V4.

**Fixed**
- If recording is cut off by a crash, about one second is lost instead of two.
- The "Left / right" position setting moved the arm the opposite way from the phone when it was held in the left hand.
- Game sound in recordings is no longer 15 ms behind the picture.
- A finished recording could be named by its temporary MKV file for a moment, which the MP4 conversion then deletes.
- The phone no longer takes up a hotbar slot or hides your item: it is held in the off hand.
- With Simple Voice Chat, CraftPhone's keys no longer collide with its keys (K open, U take out, Y mute), and push-to-talk is respected in its groups.
- "Hide message text" while recording also covers the chat list, quoted replies, notification lists and the lock screen.
- Quitting right after typing a note could bring back an older version of it.
- The question whether a call may be recorded is always readable in full, also with a long name.

## 0.4.0 - 2026-12-16
- Physical phone: a 3D phone in your hand in first and third person, with a live screen (lock, home, apps, calls, always-on clock, notification glow) and animations for taking out, opening, closing, putting away, unlocking and screen off.
- Keys: H take out / put away, M open, G interact, Left Alt mouse mode, Close (unbound); right-click opens the held phone (left-click optional); Phone button on the pause menu; on-screen prompt. Default open key changed from P (vanilla Social Interactions) to M.
- Safety: death, disconnect and world changes store the phone; dimension change, water, gliding and sleeping put it away (setting); switching hotbar slot puts a main-hand phone away.
- Cosmetics: 4 models, 10 colours, 6 cases, 8 wallpapers, brightness, size, position, tilt, animation speed, sounds.
- Optional server companion (same jar on a server): `craftphone:phone` item with recipe, and other players see who holds a phone.
- Discover app: search by username, display name or verified Minecraft name; suggestions; online / in game / on phone; recently met. Profiles show CraftPhone status and Minecraft activity separately, mutual friends, and every friend action.
- Privacy & status settings; Minecraft account linking verified by Mojang; notices when a request is declined.
- Backend: discovery endpoints, presence privacy, activity frames, Minecraft link and nearby (mutual sighting), migration V3.

## 0.3.0 - 2026-12-16
- Echo cancellation for calls on speakers (pure Java, on by default, toggle in Settings > Calls & audio): frequency-domain adaptive filter (170 ms of room echo), foreground/background filters for double talk, automatic sound-card delay alignment up to 0.5 s, residual echo suppression. Adds 5 ms of latency.

## 0.2.0 - 2026-12-16
- Voice calls: Phone app (recents, contacts), Call button in chats, incoming/in-call screen (also over the lock screen), in-game call and microphone indicator, mute, push-to-talk key, group calls up to 8.
- Audio: Opus at 24 kbps with in-band error correction, jitter buffer with packet-loss concealment, adaptive noise gate, mic/speaker selection, call volume, microphone loopback test.
- Backend: call signalling and history (migration V2), Opus relay at /voice with mute enforcement and limits.
- Fixed: jitter buffer mis-numbered packets after any out-of-order arrival.

## 0.1.0 - 2026-12-16
First working build.
- Client mod for Minecraft 1.21.11: phone frame, lock screen with PIN, home screen with pages and dock, app switcher, notification shade and in-game toasts, 10 themes, settings, global search.
- 22 apps: Messages, Friends, Account, Gifts, Browser, Google, YouTube, Twitch, TikTok, Discord, Notes, To-do, Calendar, Calculator, Clock, Weather, Servers, Waypoints, Gallery, Search, Alerts, Settings.
- Backend (Spring Boot 4.2, PostgreSQL/H2): accounts with rotating tokens, friends, blocks, reports, direct and group chat with ordered idempotent delivery, presence, typing, gifts with idempotent transfers, WebSocket events.
- Fixed during testing: start-up crash from querying GLFW before it was initialised; typing going to a hidden field after switching apps; app content drawing over the navigation bar; refresh-token reuse revocation being rolled back.
