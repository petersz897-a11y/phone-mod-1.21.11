# Security model

## What is protected and how
- **Passwords**: BCrypt (cost 11) on the server; never stored or logged on the client (the field is cleared after the request). Login runs a dummy BCrypt check for unknown usernames so timing doesn't reveal which names exist.
- **Tokens**: 256-bit random, opaque. The server stores only SHA-256 hashes. Access tokens live 15 minutes (memory only on the client). Refresh tokens live 30 days, rotate on every use, and presenting an already-rotated refresh token revokes that session.
- **Transport**: the backend speaks plain HTTP/WS; run it behind a TLS reverse proxy (Caddy/nginx/Traefik) for anything beyond localhost. The phone warns when a non-local server address uses `http://`. WebSocket tokens go in the first frame, never in URLs.
- **Authorisation**: every rule is checked server-side: friendship for direct chats and gifts, membership for reading/sending, blocks in both directions, admin role for group management, sender ownership for edits/deletes, inventory count for gifts.
- **Integrity**: message order from a locked per-conversation sequence; idempotency keys on messages and gift transfers; inventory can't go negative (`count > 0` guard + CHECK constraint).
- **Abuse limits**: per-IP and per-username login limits, per-user message/gift/friend-request/report limits (in-memory; per instance).
- **Errors**: one JSON envelope; internal exceptions are logged and returned as a generic message.
- **Local data**: settings, notes, waypoints, bookmarks in `config/craftphone/`. PIN stored as PBKDF2-SHA256 (120k iterations, random salt).
- **Calls**: the audio socket requires a valid access token and an answered call; muted users' audio is dropped by the server; packets are size- and rate-limited; nothing is recorded or stored. Microphone use is shown by a red dot in the in-game indicator.
- **Links**: only `http(s)` and an allow-listed `discord:` scheme can be opened; typed text can't launch local files or programs.

## Known gaps (fix before a public launch)
- The refresh token is stored in a JSON file (`config/craftphone/data/account.json`) readable by the Windows user account. Planned: Windows Credential Manager.
- Messages are encrypted in transit (with TLS) and stored in plain text on the server. **Not end-to-end encrypted.** Database backups must be encrypted.
- Rate limits are per backend instance (use Redis for several replicas).
- No password-reset email (needs an email provider); account recovery is not available yet.
- No moderator UI; reports are stored in the `reports` table only.
- Privacy policy, terms and a jurisdiction-specific legal review are required before public release.

## Privacy by design
No telemetry. Nothing is uploaded unless the user sends it: coordinates, screenshots and server lists stay local. Presence is visible only to friends and hidden by the "invisible" status. Profile bio visibility: public, friends or private.

Report vulnerabilities privately to the project owner; do not open public issues for them.
