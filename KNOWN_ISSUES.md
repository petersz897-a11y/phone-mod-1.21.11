# Known issues and limits

Details and measurements are in `reports/`. Everything here is true for version 1.6.0.

## Never tried, so unknown
- **Real webcams in a call.** Video calls were tested with a generated picture. The one webcam that could be opened on the test PC delivered only black pictures.
- **Echo cancellation on real speakers.** Measured only in simulated rooms; the test PC plays through a headset that its microphone can't hear.
- **Two homes, two cities.** All two-player tests ran two Minecraft games on one PC. Nobody has called over the internet yet. A call through the TURN relay works on a test server at GitHub.
- **The public server setup with a real address.** `setup.sh`, Docker Compose and the relay run on test machines at GitHub with every change. Nobody can reach those from outside, so the https certificate and a server at a real provider are untested.
- **Minecraft account linking** with real Microsoft accounts, and seeing each other's phones that way.
- **macOS.** Never run; GitHub had no Mac free for the test. Linux was tested on Ubuntu 24.04 without a graphics card, sound or FFmpeg, so speed, calls with real sound and recording are unknown there.

## Other Minecraft versions
- Each file works on exactly the Minecraft version in its name.
- The files for 1.20.4 and older are built for Java 17, the Java these versions come with, but were tested on Java 21.
- While the graphics card records, the game runs at 66 FPS or less, or the video would stand still ([why](reports/recording-stall.md)). Recording Studio > Settings can switch the limit off. If another game keeps the card busy at the same time, NVIDIA's encoder stands still for seconds and most of the video is repeats. The limit can't slow down the other game. Choose the AMD encoder in the settings then, if the PC has one: on the test PC it kept 60 FPS at 4K beside another game.
- A recording's first second can still repeat pictures while the encoder starts. Now and then a short 1080p recording loses more than that (cause not found).
- While the game's window is minimized, the video stands still.
- 1.19.4 and older: emoji that the phone's own font doesn't have show as boxes. Text and the phone's own symbols are fine.
- On some of them the key names in the hint above the phone can be small letters ("[g]"), as Minecraft itself writes them there.
- Simple Voice Chat calls and the messages with Minecraft servers were only tried on 1.21.11.
- Minecraft 26.1 and newer: no release. The source has unfinished work for them, and 26.3 and 26.4.1 sometimes crash while starting (cause not found).

## Calls
- When both sides talk at once on speakers, parts of your own voice get quieter, most in the first seconds. Headphones remain best. If Windows can't provide the speaker sound, only the call's own sound is removed, and the settings say so.
- Noise suppression treats steady sounds as noise, so a held note of an instrument suffers. It can be switched off.
- Sound and video go directly between the players, or through a TURN server; sound also has the account server as fallback. All of it is end-to-end encrypted, except the sound in a Simple Voice Chat group; the call screen says which. The server sees who calls whom and when. In a direct call the others could see your IP address: Settings > Calls & audio > "Direct connection" switches that off for sound.
- Video calls are limited to 4 people. More needs a media server (see `reports/video-calls.md`). Sound and picture are not synchronised by a shared clock.
- Whoever loses the connection to the server for more than about 20 seconds leaves the call. Without Redis, a restart of the backend ends all calls.
- In a Simple Voice Chat group the speaking dots stay idle, and volume per person is set in Simple Voice Chat's own screen.

## Messages and encryption
- A new phone or game folder has no old messages. Versions before 0.5.0 can neither read nor write in encrypted chats.
- Without a system credential store, sending messages and calls are off, with the reason on screen.
- The first keys of a contact are trusted until you compare safety numbers. The MLS library is young and has no independent audit that we know of. The rest is in `reports/e2ee.md`.
- Encrypted history and keys stay on the PC after signing out. Account > Security > "Clear this PC" removes them.
- Phones in a chat with a Minecraft server need version 0.7.0: older ones don't confirm messages and don't say that the server's owner can read them.

## Messages with Minecraft servers (plugin)
- Tried on a real Paper 1.21.11 server on one PC only: not over the internet, not beside other plugins (chat, permissions). The test plan for that is in `deployment/relay/README.md`.
- The server decrypts messages for its players, so whoever runs it can read them, and its key lies in the plugin's folder.
- The names in `[Steve@Server]` are what that server says. The relay can't check them.
- Deleting a message helps only until the player has seen it, and it can't be edited.
- Text only: no calls, gifts, groups or pictures. After a crash a player may see one message twice.

## App Store and cases
- The App Store shows what is in the folder `store/` on this project's main branch on GitHub. There are only games made for the phone, not games from other stores.
- Opening the App Store asks GitHub for the list, so GitHub sees your IP address, as with any website. Nothing else is sent.
- Games need the phone's browser: Edge or Chrome on the PC, or the Chromium that the Browser app offers to download. They have no sound. A round that you leave waits for two minutes; after that the page is closed and the next round starts anew. Best scores stay.
- Other players see your phone without its case and without what hangs on it. What hangs on a case is hidden while the phone lies on its side.

## Recording Studio
- Needs FFmpeg on the PC (not bundled). 4K needs a graphics card that can encode it. A recording is called "native 4K" only when the game really renders 3840x2160.
- "Game audio: this game only" does not contain sound from web pages in the phone's browser. It does contain voices from a voice chat mod.
- The Camera films with at most 1080 pixels on the short side. An upright picture is a 9:16 part of your window, so it is as sharp as the window: 608x1080 in a window 1080 pixels high.
- For the front camera the game draws the world a second time, so it runs slower while the Camera shows you. The back camera costs nothing extra. Shader packs blend each picture with the one before, so with one, selfies and your own view are grainier or blurrier while the Camera shows you.
- The Camera's pictures were tested with the shader packs Photon and Eclipse, not with others.
- While the Camera films, the red REC mark shows in the corner of your window too, as with every recording. It is not in the video.
- F1 hides Minecraft's whole overlay, the red REC mark too.
- Consent for recording a call is enforced by the server's signals and by the mod. A modified client could record anyway, like any screen recorder.
- A third person joining during a recording is handled by the server (it stops) but was tested only there, not in the game.

## In-phone browser
- You sign in yourself, on the site's own page in the phone. Google refuses sign-ins in some embedded browsers, and sites can show a puzzle, because PhoneOS doesn't hide that a program controls the browser. Signed-in use was not tested.
- Discord voice and video in the phone, and paid streaming services with copy protection (DRM), were not tested.
- TikTok asks guests to log in or to pick interests after about four videos: that is TikTok's own rule. Turn the wheel again or use the window's X to go on, or sign in. The phone shows TikTok's computer version, because the phone version gives guests two videos and then only points to the app.
- The mouse wheel turns Shorts and TikTok videos with the PC's own Edge or Chrome. If those sites change their pages, that can stop working until an update.
- Twitch shows its own "open the app" window over the video; close it with the X. "Open the app" does nothing. TikTok's website sends about 576p (576x1024 upright).
- Full screen shows the video as large as the turned phone: 1080p in a window 1440 pixels high, 1440p in a 4K window. When the game runs below 50 FPS, the video is limited to about 30 pictures a second, so that the game keeps its speed. On a slow connection YouTube steps down by itself. The first video after installing starts blurry and is at 1080p after some seconds.
- A call that comes in turns the phone upright again. The Recording Studio's "phone only" mode records the turned video lying on its side.
- A page inside another site's page (an embedded player) can't be asked whether you are typing in it, so the keys belong to it after a tap. Right-click to walk again.
- A few sites hide their text fields from scripts (closed shadow roots). The phone can't tell that you are typing there, so letters are lost and the movement keys walk.
- No file uploads, camera, location or notifications, and no right-click menu. The microphone works only on sites where you turn it on in the menu.
- Minecraft's volume sliders don't affect web pages.
- A Twitch stream can stop for a second or two shortly after it starts, then goes on by itself (watched for 45 seconds, three times, on 1.21.11).
- Without Edge and Chrome, the downloaded Chromium has no H.264, AAC or DRM and no sandbox of its own (it runs with low Windows rights instead): YouTube plays, most of TikTok and Twitch doesn't.
- Linux: tested with Chrome and Edge on Ubuntu 24.04, on a page of our own, not on YouTube and the other sites. macOS: the code exists but was never run. Without Chrome or Edge there is no in-phone browser on either.

## Phone and home screen
- On the flat phone in a very small window (854x480) some long hints and names end in dots.
- A map in your main hand is held with both hands, as always in Minecraft, so beside the phone you see three.
- The phone in your off hand covers a shield or torch held there. With an empty main hand, right-click opens the phone instead of raising the shield. You can move it to the main hand in Settings > Physical phone.
- Other players see your phone only if the server runs the PhoneOS companion, or if both of you use the same account server and linked a Minecraft account. The second way takes a few seconds, always shows the phone in the default hand, and doesn't work on offline-mode servers.
- G is also Minecraft's "Quick Actions" key, which does something only on servers that offer such a menu. Rebind either one there.
- Existing installs keep their saved keys. With Simple Voice Chat, new installs use K, U and Y instead of M, H and N; if you installed an earlier build, check J and N under Controls.
- Folders can't be nested, and the clock is the only widget (it also shows friends online).
- A Fabric server with PhoneOS installed, and a world opened to LAN, let only players in who have PhoneOS too, because the mod adds an item. Other servers, also Paper with the plugin, are open to everybody.

## Other mods
- Tested together on 1.21.11: 97 mods of one player, among them Sodium, Iris, ImmediatelyFast, Entity Culling, C2ME, Xaero's maps, Simple Voice Chat and WorldEdit, and the shader packs Photon 1.4 and Eclipse. Other shader packs, and Iris on older Minecraft versions, were not tried.
- With so many mods, some use the same keys: K also switches Iris shaders, U is Xaero's waypoint list, and Left Alt belongs to FreeLook. One key press then does both, or only the other mod's part. Change the phone's keys under Options > Controls > Key Binds.
- With a shader pack the edges of the phone in the hand are not smoothed by the phone itself.
- Dynamic FPS slows the phone down, calls included, while the game's window is in the background. Its settings can switch that off.

## Server
- No password-reset email and no moderator screens yet.
- While Redis is unreachable, rate limits are counted per server instance.

## Games
- The strongest computer level in chess is that of a casual player. There is no clock and no offer of a draw.
- One running game of each kind with each friend.
