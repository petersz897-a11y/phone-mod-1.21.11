# Known issues and limits

Details and measurements are in `reports/`. Everything here is true for version 0.5.0.

## Never tried, so unknown
- **Real webcams in a call.** Video calls were tested with a generated picture. The one webcam that could be opened on the test PC delivered only black pictures.
- **Echo cancellation on real speakers.** Measured only in simulated rooms; the test PC plays through a headset that its microphone can't hear.
- **Docker Compose** has never been started (Docker isn't installed on the build PC). Redis mode was tested against a Redis stand-in in Java, not a real Redis server.
- **Two separate computers**, networks that lose packets, and TURN relays. All two-player tests ran two Minecraft games on one PC.
- **Minecraft account linking** with real Microsoft accounts, and seeing each other's phones that way.
- **macOS and Linux.** Only Windows 11 x64 was run. The in-phone browser exists for Windows x64 only.
- **Other mods**: only Simple Voice Chat was tested alongside. Sodium, Iris, shader packs and mods that change the first-person hands were not.

## Calls
- In a group video call your own picture covers part of the name of the person beside it.
- When both sides talk at once on speakers, parts of your own voice get quieter, most in the first seconds. Headphones remain best. If Windows can't provide the speaker sound, only the call's own sound is removed, and the settings say so.
- Noise suppression treats steady sounds as noise, so a held note of an instrument suffers. It can be switched off.
- Calls go through your CraftPhone server, video directly between players (or through a TURN server). Both are end-to-end encrypted, except the sound in a Simple Voice Chat group; the call screen says which. The server sees who calls whom and when.
- Video calls are limited to 4 people. More needs a media server (see `reports/video-calls.md`). Sound and picture are not synchronised by a shared clock.
- Whoever loses the connection to the server for more than about 20 seconds leaves the call. Without Redis, a restart of the backend ends all calls.
- In a Simple Voice Chat group the speaking dots stay idle, and volume per person is set in Simple Voice Chat's own screen.

## Messages and encryption
- A new phone or game folder has no old messages. Versions before 0.5.0 can neither read nor write in encrypted chats.
- Without a system credential store, sending messages and calls are off, with the reason on screen.
- The first keys of a contact are trusted until you compare safety numbers. The MLS library is young and has no independent audit that we know of. The rest is in `reports/e2ee.md`.
- Encrypted history and keys stay on the PC after signing out; there is no button to remove them.
- The server's log of key changes is never trimmed.

## Recording Studio
- Needs FFmpeg on the PC (not bundled). 4K needs a graphics card that can encode it. A recording is called "native 4K" only when the game really renders 3840x2160.
- "Game audio: this game only" does not contain sound from web pages in the phone's browser. It does contain voices from a voice chat mod.
- F1 hides Minecraft's whole overlay, the red REC mark too.
- Consent for recording a call is enforced by the server's signals and by the mod. A modified client could record anyway, like any screen recorder.
- A third person joining during a recording is handled by the server (it stops) but was tested only there, not in the game.

## In-phone browser
- No H.264, AAC or DRM: YouTube plays, but many Twitch and TikTok videos and paid streaming services won't. The system browser is one tap away.
- Pages can't ask for the microphone, camera, location or notifications. No file uploads and no right-click menu.
- Chromium's own sandbox is off (the library doesn't support it). Instead it runs in a separate process with low Windows rights.
- Minecraft's volume sliders don't affect web pages.

## Phone and home screen
- On the flat phone in a very small window (854x480) some long hints and names end in dots.
- The phone in your off hand covers a shield or torch held there. With an empty main hand, right-click opens the phone instead of raising the shield. You can move it to the main hand in Settings > Physical phone.
- Other players see your phone only if the server runs the CraftPhone companion, or if both of you linked a Minecraft account.
- G is also Minecraft's "Quick Actions" key, which does something only on servers that offer such a menu. Rebind either one there.
- Existing installs keep their saved keys. With Simple Voice Chat, new installs use K, U and Y instead of M, H and N; if you installed an earlier build, check J and N under Controls.
- Folders can't be nested, and the clock is the only widget.
- Whether players without the mod can join a server that has the companion is untested.

## Server
- No password-reset email and no moderator screens yet.
- While Redis is unreachable, rate limits are counted per server instance.
