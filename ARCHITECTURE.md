# Architecture

```
 Minecraft client (Fabric mod)                       CraftPhone backend (Spring Boot)          PostgreSQL
 ┌─────────────────────────────┐   HTTPS REST /api/v1   ┌──────────────────────────────┐   JDBC  ┌──────────┐
 │ PhoneScreen (render thread) │ ─────────────────────▶ │ Controllers -> Services      │ ──────▶ │ Flyway V1│
 │ PhoneOS / apps / Ui toolkit │   WSS /ws (events)     │ RealtimeHandler + Presence   │         └──────────┘
 │ BackendClient (async)       │ ◀───────────────────── │ TokenService, RateLimiter    │
 │ integrations/ (web, weather)│                        └──────────────────────────────┘
 └─────────────────────────────┘ ── https ──▶ official sites (YouTube, Twitch, ...) in the system browser
                                 ── https ──▶ Open-Meteo (weather)
```

## Client mod (`client-mod/`, package `dev.craftphone`)
- `CraftPhoneClient`: client entrypoint. Registers keybinds (M open, H take out / put away, G interact, Left Alt mouse mode, Close unbound, push-to-talk), HUD elements, the third-person feature renderer, the companion receiver, the pause-menu Phone button, and the tick hook.
- `companion/CraftPhoneCommon`: main entrypoint, runs on clients and servers. Registers the `craftphone:phone` item and the held-phone payloads; on a server it relays who holds a phone. The mod's `environment` is `*`: client-only use works on any server, installing it on a server turns on the companion.
- `hold/`: `PhoneHold` (pure state machine, unit-tested), `HeldPhoneController` (keys, clicks, screen sync, safety resets, auto put-away, live-screen snapshot, reporting to companion and backend), `HeldPhones` (other players holding a phone), `PhoneCosmetics` (models, cases, colours, wallpapers).
- `render/`: `HeldPhoneRenderer` (3D box phone + live screen, first person), `PhoneFeatureRenderer` (third person), `ScreenPainter` (pure: draws the held screen from a small snapshot through a `Canvas`), `PhoneTextures` (case patterns generated at runtime). Rendering only reads state.
- `mixin/`: `HeldItemRendererMixin` (first-person hand), `MinecraftClientMixin` (right/left click), `BipedEntityModelMixin` (arm pose).
- `os/`: `PhoneOS` (lock state, running apps, recents, notifications), `Settings` + `JsonStore` (JSON in `config/craftphone/`, atomic writes on a background thread), `PinHasher` (PBKDF2), `NotificationCenter` (thread-safe, bounded to 100).
- `ui/`: `PhoneScreen` (frame, status bar, nav bar, switcher, notification shade), `HomeScreen`, `LockScreen`, `NotificationToast` (HUD), and the immediate-mode toolkit `Ui` (buttons, rows, toggles, inputs; hit regions recorded during render), `TextInput`, `Gfx`, 10 `Themes`.
- `app/`: `PhoneApp` base class (lifecycle: `onOpen`, `onClose`, `render`, `back`, input), `AppRegistry` (one line per app, lazy factories), `Scroll`.
- `apps/`: 22 apps. Account-backed apps use `BackendClient`; local apps use their own `JsonStore`.
- `net/BackendClient`: `java.net.http` REST + WebSocket. All callbacks land on the client thread. Access token kept in memory only; refresh token persisted. Reconnects with exponential backoff and jitter; on reconnect, apps re-fetch missed messages by sequence number.
- `e2ee/`: `E2ee` (engine for one device, own thread), `MlsGroup`/`MlsKeys`/`MlsState` (Bouncy Castle MLS), `CallCrypto`/`SFrame`/`CallKeys` (audio and signals), `SecretFiles` (encrypted files), `SafetyNumber`.
- `integrations/`: one adapter per external service. `ExternalLinks` only opens http(s) and a short allow-list of app schemes. `WeatherService` (Open-Meteo, no key). A failure in one adapter only affects its own app.

## Backend (`backend/`, package `dev.craftphone.backend`)
- Plain Spring MVC + `JdbcClient` (explicit SQL, no ORM), Flyway migrations, Jackson 3.
- Auth: opaque random tokens; only SHA-256 hashes stored; access 15 min, refresh 30 days with rotation and reuse detection; BCrypt(11) passwords; per-IP and per-username rate limits.
- `AuthInterceptor` guards `/api/v1/**` (except register/login/refresh). Every permission (friendship, membership, block, ownership) is checked server-side.
- Messages: per-conversation `seq` assigned under a row lock gives total order; `(sender_id, client_id)` unique makes sends idempotent. Events are pushed after commit; the database is the record, and clients catch up with `?after=seq`.
- `e2ee/`: key packages, an ordered log of opaque entries, one commit per epoch.
- Gifts: inventory decrement guarded by `count > 0`; `(from_id, idempotency_key)` unique.
- Realtime: `/ws`, auth in the first frame (no tokens in URLs), presence per user across devices, invisible status honoured. Clients send `activity` frames (in Minecraft, phone open, server if shared, holding phone); the backend never infers "in Minecraft" from a connection.
- Discovery (`discovery/`): search, suggestions, online and "recently met" lists over the same privacy rules as profiles (`UserService.view`: `discoverable`, `show_status`, `show_activity`, `share_server`, `show_mutuals`). `MinecraftController`: account linking through Mojang's `hasJoined` and the "nearby" mutual-sighting check.

## Physical phone: rendering and multiplayer
```
 keys/clicks -> HeldPhoneController -> PhoneHold (states, progress) -> PhoneScreen when opening finishes
                      | snapshot (theme, apps, clock, call, unread) ~ each tick
 first person: HeldItemRendererMixin -> HeldPhoneRenderer (body + ScreenPainter screen)
 third person: PhoneFeatureRenderer (+ BipedEntityModelMixin arm pose)
 others' phones: server companion relay (same server)  or  backend /minecraft/nearby (linked accounts, mutual sighting)
```
Friends, discovery, messages, notifications and calls never depend on the Minecraft server: they go through the CraftPhone backend, so players on different servers (or none) can find and talk to each other.

## Data flow: sending a message
Phone creates a `clientId`, shows the bubble as "Sending...", POSTs. Server checks friendship/membership/blocks, stores with the next `seq`, returns it, then pushes `message.new` to every member's live sockets. The other phone shows a notification (or appends to the open chat, filling any sequence gap first). A retry with the same `clientId` returns the stored message without a second event.
