# Known issues and limits

- No voice/video calls yet. No Phone app is shown, so nothing pretends to call.
- No embedded browser: web apps open your normal browser.
- Small windows (e.g. 854x480 at GUI scale 2) show only two rows of icons per home page; labels are shortened.
- Home screen rearranging uses right-click > Move earlier/later (no drag-and-drop yet).
- Multi-line notes editor always types at the end of the text (no cursor movement in multi-line fields).
- The rate limiter and presence are per backend instance; running several replicas needs Redis.
- Empty group conversations remain after every member's account is deleted.
- Refresh token stored in a JSON file, not Windows Credential Manager.
- Docker Compose file not executed on the build machine.
- Gifts app UI not covered by automated tests (backend transfer logic is).
