# Security model

## What is protected and how
- **Passwords**: BCrypt (cost 11) on the server; never stored or logged on the client (the field is cleared after the request). Login runs a dummy BCrypt check for unknown usernames so timing doesn't reveal which names exist.
- **Tokens**: 256-bit random, opaque. The server stores only SHA-256 hashes. Access tokens live 15 minutes (memory only on the client). Refresh tokens live 30 days, rotate on every use, and presenting an already-rotated refresh token revokes that session.
- **Transport**: the backend speaks plain HTTP/WS; run it behind a TLS reverse proxy (Caddy/nginx/Traefik) for anything beyond localhost. The phone warns when a non-local server address uses `http://`. WebSocket tokens go in the first frame, never in URLs.
- **Authorisation**: every rule is checked server-side: friendship for direct chats and gifts, membership for reading/sending, blocks in both directions, admin role for group management, sender ownership for edits/deletes, inventory count for gifts.
- **Integrity**: message order from a locked per-conversation sequence; idempotency keys on messages and gift transfers; inventory can't go negative (`count > 0` guard + CHECK constraint).
- **Abuse limits**: per-IP and per-username login limits, per-user message, gift, friend-request, report, call-signal and key limits. Shared between backends through Redis; while Redis is unreachable each backend counts for itself.
- **Minecraft servers** sign in with a secret of at least 24 random characters from the relay's config file, sent only over HTTPS. A changed or removed secret ends the connection. They can write only to people who accepted them, take no calls and join no groups. An invite code keeps strangers from registering. Messages to and from them are logged without their text.
- **Errors**: one JSON envelope; internal exceptions are logged and returned as a generic message.
- **Sign-in token**: in the Windows Credential Manager (macOS Keychain and Linux Secret Service are written, tested only with a stand-in). Without a store the token is kept only until the game closes.
- **Local data**: settings, notes, waypoints, bookmarks in `config/craftphone/`. PIN stored as PBKDF2-SHA256 (120k iterations, random salt). Encryption keys and message history in `config/craftphone/e2ee/` are AES-256-GCM encrypted; the key is only in the operating system's credential store.
- **Calls**: the audio socket requires a valid access token and an answered call; muted users' audio is dropped by the server; packets are size- and rate-limited; nothing is recorded or stored by the server, which relays encrypted audio it cannot decode. Microphone use is shown by a red dot in the in-game indicator.
- **Messages and calls**: end-to-end encrypted with MLS (RFC 9420, Bouncy Castle) and SFrame (RFC 9605). The server stores public keys and ciphertext, and refuses plain text in encrypted chats. Safety numbers show whether somebody sits in between. Not covered: metadata, older messages, call audio in a Simple Voice Chat group.
- **Video**: goes directly between the players over DTLS-SRTP; the fingerprints are sealed and signed with the chat's keys, so the server can't sit in between. Players in a video call can see each other's IP addresses unless both use a TURN server.
- **Recording**: only on the player's own PC, always with a visible red mark (except when F1 hides all overlays). Recording during a call needs everybody's consent, whatever is recorded; it stops when somebody withdraws it, joins, or the connection drops. A modified client can't be prevented from recording.
- **In-phone browser**: the PC's own Edge or Chrome with its sandbox on, updated by Windows. It uses its own profile, so it sees none of your normal browser's cookies or passwords, and it is controlled over a private pipe, not a network port. Only web addresses are opened; links to other programs and local files are stopped; camera, location and notifications are refused, the microphone unless you allow it for a site; downloads ask first and are marked as coming from the internet. Sign-ins are stored in that profile on your PC (`%LOCALAPPDATA%\PhoneOS\browser`); private tabs store nothing. The fallback Chromium has no sandbox of its own and runs with Windows' low integrity level instead; its download is checked against a fixed SHA-256 checksum.
- **FFmpeg**: started with a list of arguments, never through a shell; device names are checked.
- **Links**: only `http(s)`, and always inside the phone; typed text and pages can't launch local files or programs.
- **Minecraft linking**: the backend hands out a one-off random server id (2-minute expiry); the game announces it to Mojang's session server using its own login, exactly like joining a server; the backend then asks Mojang `hasJoined`. PhoneOS never receives a password, Microsoft token or Minecraft access token, and stores only the confirmed UUID and name. Typed-in names are never shown as verified. A newer proof moves the link.
- **Discovery and presence**: every list (search, suggestions, online, recently met) applies blocks and each user's `discoverable` setting; status, activity and server follow `show_status`, `show_activity` and `share_server`; "invisible" always looks offline. "In Minecraft" only comes from the user's own client. The server address is not even sent unless the user shares it.
- **Nearby / recently met**: answers only for linked players who both report seeing each other within 2 minutes, so UUID probing reveals nothing; both sides can opt out (`allow_encounters`, `show_held_phone`).
- **Server companion**: relays only a held/screen-on flag per player, to players on the same server.

## Known gaps (fix before a public launch)
- Messages from before the encryption and the metadata of all messages (who, when, how long) are stored in plain text on the server; database backups must be encrypted. New messages and calls are end-to-end encrypted, with the limits in `reports/e2ee.md` (trust on first use, metadata, young MLS library without an audit).
- The log of encryption key changes is emptied only 90 days after every device has read it. An account can cause up to 200 changes an hour, so watch the size of the database.
- **Minecraft servers with the plugin** are one more reader: messages are encrypted up to the plugin, which decrypts them for the players. Its key and secret are plain files in the plugin's folder. The phone says so in the chat.
- The relay believes the `X-Forwarded-For` header of whoever connects to it, so its port must only be reachable by the web server in front (`server.address: 127.0.0.1`).
- Encrypted history and keys stay on the PC after signing out, until "Clear this PC" in Account > Security removes the key and the files.
- The encryption was reviewed in four rounds by a second AI agent, not by a professional auditor.
- The bundled WebRTC library contains FFmpeg code (LGPL) and H.264. Get a licence review before distributing publicly.
- No password-reset email (needs an email provider); account recovery is not available yet.
- No moderator UI; reports are stored in the `reports` table only.
- Privacy policy, terms and a jurisdiction-specific legal review are required before public release.

## Privacy by design
No telemetry. Nothing is uploaded unless the user sends it: coordinates, screenshots and server lists stay local. Presence is visible only to friends by default (configurable: everyone / friends / nobody) and hidden by the "invisible" status. Your Minecraft server is shared with nobody by default. Profile bio visibility: public, friends or private.

Report vulnerabilities privately to the project owner; do not open public issues for them.
