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
- `CraftPhoneClient`: entrypoint. Registers the P keybind, the HUD toast, a tick hook (timers), and resumes the saved session once the game has started. Nothing runs per frame while the phone is closed except the toast's early-out check.
- `os/`: `PhoneOS` (lock state, running apps, recents, notifications), `Settings` + `JsonStore` (JSON in `config/craftphone/`, atomic writes on a background thread), `PinHasher` (PBKDF2), `NotificationCenter` (thread-safe, bounded to 100).
- `ui/`: `PhoneScreen` (frame, status bar, nav bar, switcher, notification shade), `HomeScreen`, `LockScreen`, `NotificationToast` (HUD), and the immediate-mode toolkit `Ui` (buttons, rows, toggles, inputs; hit regions recorded during render), `TextInput`, `Gfx`, 10 `Themes`.
- `app/`: `PhoneApp` base class (lifecycle: `onOpen`, `onClose`, `render`, `back`, input), `AppRegistry` (one line per app, lazy factories), `Scroll`.
- `apps/`: 22 apps. Account-backed apps use `BackendClient`; local apps use their own `JsonStore`.
- `net/BackendClient`: `java.net.http` REST + WebSocket. All callbacks land on the client thread. Access token kept in memory only; refresh token persisted. Reconnects with exponential backoff and jitter; on reconnect, apps re-fetch missed messages by sequence number.
- `integrations/`: one adapter per external service. `ExternalLinks` only opens http(s) and a short allow-list of app schemes. `WeatherService` (Open-Meteo, no key). A failure in one adapter only affects its own app.

## Backend (`backend/`, package `dev.craftphone.backend`)
- Plain Spring MVC + `JdbcClient` (explicit SQL, no ORM), Flyway migrations, Jackson 3.
- Auth: opaque random tokens; only SHA-256 hashes stored; access 15 min, refresh 30 days with rotation and reuse detection; BCrypt(11) passwords; per-IP and per-username rate limits.
- `AuthInterceptor` guards `/api/v1/**` (except register/login/refresh). Every permission (friendship, membership, block, ownership) is checked server-side.
- Messages: per-conversation `seq` assigned under a row lock gives total order; `(sender_id, client_id)` unique makes sends idempotent. Events are pushed after commit; the database is the record, and clients catch up with `?after=seq`.
- Gifts: inventory decrement guarded by `count > 0`; `(from_id, idempotency_key)` unique.
- Realtime: `/ws`, auth in the first frame (no tokens in URLs), presence per user across devices, invisible status honoured.

## Data flow: sending a message
Phone creates a `clientId`, shows the bubble as "Sending...", POSTs. Server checks friendship/membership/blocks, stores with the next `seq`, returns it, then pushes `message.new` to every member's live sockets. The other phone shows a notification (or appends to the open chat, filling any sequence gap first). A retry with the same `clientId` returns the stored message without a second event.
