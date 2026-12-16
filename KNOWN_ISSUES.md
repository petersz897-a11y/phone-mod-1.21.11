# Known issues and limits

- Echo cancellation is verified only in simulated rooms, not on real speakers yet. It removes the call's own sound, not Minecraft's game sounds or other apps (they are not its reference), so on speakers the other side can hear your game. Headphones remain best. If the speaker and mic threads drift apart (heavy lag spikes), it re-aligns within ~3 s, leaking some echo meanwhile.
- Push-to-talk only works while the phone screen is closed (Minecraft only reports held keys during gameplay).
- Minecraft's own sounds are not lowered during calls; use Call volume in Settings > Calls & audio.
- Calls are relayed through your CraftPhone server (not peer-to-peer): audio is encrypted in transit with TLS but the server could technically read it. Not end-to-end encrypted.
- Live call state is held in memory by one backend instance: restarting the backend ends calls in progress.
- No video calls.
- No embedded browser: web apps open your normal browser.
- Small windows (e.g. 854x480 at GUI scale 2) show only two rows of icons per home page; labels are shortened.
- Home screen rearranging uses right-click > Move earlier/later (no drag-and-drop yet).
- Multi-line notes editor always types at the end of the text (no cursor movement in multi-line fields).
- The rate limiter and presence are per backend instance; running several replicas needs Redis.
- Empty group conversations remain after every member's account is deleted.
- Refresh token stored in a JSON file, not Windows Credential Manager.
- Docker Compose file not executed on the build machine.
- Gifts app UI not covered by automated tests (backend transfer logic is).
