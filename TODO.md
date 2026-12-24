# TODO (in order)

Needs a person or hardware that wasn't there:
1. Call with a real webcam, and echo cancellation on real speakers.
2. Start the Docker Compose setup once, with real PostgreSQL and Redis (needs Docker Desktop).
3. Link two real Microsoft accounts and check that both see each other's phones.
4. Call between two separate PCs, over a slow network and through a TURN server.

Next to build:
5. Cleanup for the encryption key-change log. It must not simply delete rows: a phone whose place in the log is gone treats the server as reset (see `reports/e2ee.md`).
6. A button that removes the encrypted history from this PC.
7. Moderator endpoints (suspend, ban, appeals) and password reset by email.
8. Attachments (images) with type checks, size limits and expiring links, encrypted like messages.
9. Compatibility pass with Sodium, Iris and Mod Menu.
10. More widgets (friends online, weather).
11. Sign-in with Discord, Google or Twitch, once app registrations exist.
12. A media server for video calls with more than 4 people.
