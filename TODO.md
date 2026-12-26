# TODO (in order)

Needs a person or hardware that wasn't there:
1. Call with a real webcam, and echo cancellation on real speakers.
2. Start the Docker Compose setup once, with real PostgreSQL and Redis (needs Docker Desktop).
3. Link two real Microsoft accounts and check that both see each other's phones.
4. Call between two separate PCs, over a slow network and through a TURN server.
5. Put the relay online and go through the test plan with a second person on another server, see `deployment/relay/README.md`.

Next to build:
6. Voice for players of a Minecraft server without the mod (Simple Voice Chat to CraftPhone calls), see the end of `deployment/relay/README.md`.
7. A button that removes the encrypted history from this PC.
8. Moderator endpoints (suspend, ban, appeals) and password reset by email.
9. Attachments (images) with type checks, size limits and expiring links, encrypted like messages.
10. Compatibility pass with Sodium, Iris and Mod Menu.
11. More widgets (friends online, weather).
12. Sign-in with Discord, Google or Twitch, once app registrations exist.
13. A media server for video calls with more than 4 people.
