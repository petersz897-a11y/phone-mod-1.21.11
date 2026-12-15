# TODO (in order)

1. Voice calls: evaluate WebRTC for Java (e.g. webrtc-java), prototype mic capture + 1:1 call between two clients, signalling over the existing WebSocket, TURN with short-lived credentials.
2. Two-client game test: run two Minecraft clients with separate run dirs against one backend.
3. Embedded browser prototype (JCEF/MCEF-style off-screen rendering) in a separate process; keep the system-browser fallback.
4. Windows Credential Manager for the refresh token.
5. Moderator endpoints (suspend, ban, appeals) and an admin role bootstrap.
6. Attachments (images) with type sniffing, size limits, expiring links.
7. Optional server companion mod (phone item, server invites).
8. More widgets (friends online, weather, now playing); drag-and-drop home layout; folders.
9. Mod compatibility pass (Sodium, Iris, Mod Menu) and a UI-scale/resolution matrix.
10. OAuth integrations (Discord, Google, Twitch) once app registrations exist.
