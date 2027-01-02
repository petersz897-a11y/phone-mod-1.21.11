# Architecture

```
 Minecraft client (Fabric mod)                       PhoneOS backend (Spring Boot)          PostgreSQL
 ┌─────────────────────────────┐   HTTPS REST /api/v1   ┌──────────────────────────────┐   JDBC  ┌──────────┐
 │ PhoneScreen (render thread) │ ─────────────────────▶ │ Controllers -> Services      │ ──────▶ │ Flyway V5│
 │ PhoneOS / apps / Ui toolkit │   WSS /ws (events)     │ RealtimeHandler + Presence   │         └──────────┘
 │ BackendClient (async)       │ ◀───────────────────── │ TokenService, RateLimiter    │         ┌──────────┐
 │ voice/ (Opus in SFrame)     │ ◀──── WSS /voice ────▶ │ VoiceRelay (can't decode)    │ ◀─────▶ │ Redis    │
 │ video/ (WebRTC)             │                        │ SharedState                  │optional │ (shared) │
 └─────────────────────────────┘                        └──────────────────────────────┘         └──────────┘
    │ │ │ └─ DTLS-SRTP video, directly ──▶ the other players' clients (STUN, optional TURN)
    │ │ └─── stdin / loopback TCP ───────▶ FFmpeg process (Recording Studio)
    │ └───── private pipe ───────────────▶ the PC's own Edge or Chrome, invisible ── https ──▶ web pages
    └─────── https ──────────────────────▶ Open-Meteo (weather)
```

## Client mod (`client-mod/`, package `dev.craftphone`)
- `CraftPhoneClient`: client entrypoint. Registers keybinds (M open, H take out / put away, G interact, Left Alt mouse mode, Close unbound, push-to-talk), HUD elements, the third-person feature renderer, the companion receiver, the pause-menu Phone button, and the tick hook.
- `companion/CraftPhoneCommon`: main entrypoint, runs on clients and servers. Registers the `craftphone:phone` item and the held-phone payloads; on a server it relays who holds a phone. The mod's `environment` is `*`: client-only use works on any server, installing it on a server turns on the companion.
- `hold/`: `PhoneHold` (pure state machine, unit-tested), `HeldPhoneController` (keys, clicks, screen sync, safety resets, auto put-away, live-screen snapshot, reporting to companion and backend), `HeldPhones` (other players holding a phone), `PhoneCosmetics` (models, cases, colours, wallpapers).
- `render/`: `PhoneMesh` (rounded 3D body, built once per model), `PhonePet` (the figure that hangs from a case, from `pets.txt`, which `client-mod/icons/pets.py` writes), `Wallpapers` (paints the wallpapers, off the render thread), `LiveScreen` (draws the real phone screen into a texture), `PhoneLayer` (first-person phone drawn at twice the resolution), `PhoneFeatureRenderer` (third person), `ScreenPainter` (small content-free picture for the always-on display and other players' phones), `PhoneTextures`. Rendering only reads state.
- `mixin/`: small hooks for the hand, clicks, arm pose, sound volume, push-to-talk and the finished frame (recording).
- `os/`: `PhoneOS` (lock state, running apps, recents, notifications), `Settings` + `JsonStore` (JSON in `config/craftphone/`, atomic writes on a background thread), `PinHasher` (PBKDF2), `CredentialStore`/`TokenVault` (the system's credential store), `NotificationCenter` (thread-safe, bounded to 100).
- `ui/`: `PhoneScreen` (frame, status bar, nav bar, switcher, notification shade), `PhoneFont` (Roboto), `HomeScreen` + `HomeLayout` (icon sizes for every window), `TextEditor`/`TextArea` (notes), `LockScreen`, `NotificationToast` (HUD), and the immediate-mode toolkit `Ui` (buttons, rows, toggles, inputs; hit regions recorded during render), `TextInput`, `Gfx`, 10 `Themes`.
- `app/`: `PhoneApp` base class (lifecycle: `onOpen`, `onClose`, `render`, `back`, input), `AppRegistry` (one line per app, lazy factories), `Scroll`.
- `apps/`: 25 apps. Account-backed apps use `BackendClient`; local apps use their own `JsonStore`.
- `net/BackendClient`: `java.net.http` REST + WebSocket. All callbacks land on the client thread. Access token kept in memory only; refresh token in the system's credential store. Reconnects with exponential backoff and jitter; on reconnect, apps re-fetch missed messages by sequence number.
- `e2ee/`: `E2ee` (engine for one device, own thread), `MlsGroup`/`MlsKeys`/`MlsState` (Bouncy Castle MLS), `CallCrypto`/`SFrame`/`CallKeys` (audio and signals), `SecretFiles` (encrypted files), `SafetyNumber`.
- `voice/`: `CallManager` (one call, the audio route), `AudioEngine`, `VoiceProcessor` (WebRTC echo cancellation, noise suppression, volume; `EchoCanceller` as fallback), `LoopbackCapture` (what the PC plays, through WASAPI), `PushToTalk`, `GameAudioDucker`, `CallRecovery`.
- `video/`: `VideoCalls` (glue), `VideoCall`, `MeshTransport` (one WebRTC link per participant), `QualityController`, `VideoCallView`, `VideoHud`. `AudioRoute` says who carries the sound: nobody, PhoneOS or a voice chat group.
- `svc/`: optional Simple Voice Chat integration. The server side moves a call's players into a private group; only two classes touch the voice chat API, and they load only when it is installed.
- `record/`: Recording Studio. `FrameGrabber` copies frames without blocking the game, `Recorder` feeds FFmpeg, `CallConsent` asks everybody in a call.
- `browser/`: the in-phone browser. `EdgeHost` runs the PC's own Edge or Chrome without a window and speaks the DevTools protocol with it (`Cdp`, `WinPipes`); `SiteQuality` picks YouTube's resolution. The source set `browserHost` is the fallback: Chromium through JCEF in its own Java process. Both take the same commands from `BrowserEngine`, and a crash in either can't take Minecraft down.
- `integrations/`: one adapter per external service. `ExternalLinks` turns typed text into web addresses. `WeatherService` (Open-Meteo, no key). A failure in one adapter only affects its own app.

## Backend (`backend/`, package `dev.craftphone.backend`)
- Plain Spring MVC + `JdbcClient` (explicit SQL, no ORM), Flyway migrations, Jackson 3.
- Auth: opaque random tokens; only SHA-256 hashes stored; access 15 min, refresh 30 days with rotation and reuse detection; BCrypt(11) passwords; per-IP and per-username rate limits.
- `AuthInterceptor` guards `/api/v1/**` (except register/login/refresh). Every permission (friendship, membership, block, ownership) is checked server-side.
- Messages: per-conversation `seq` assigned under a row lock gives total order; `(sender_id, client_id)` unique makes sends idempotent. Events are pushed after commit; the database is the record, and clients catch up with `?after=seq`.
- `e2ee/`: key packages, an ordered log of opaque entries, one commit per epoch.
- `shared/`: `SharedState` holds what several backends must agree on (rate limits, presence leases, live calls, events): `InMemorySharedState` for one backend, `RedisSharedState` with atomic Lua scripts for several.
- `calls/`: `CallService` keeps a call as an immutable state changed by compare-and-set, with a sweeper for ring timeouts and lost players; `VoiceRelay` passes on encrypted sound; `RecordingConsentService`. `video/` only relays WebRTC signals and hands out STUN/TURN servers.
- `maintenance/CleanupJob`: hourly, removes empty groups and other leftovers.
- Gifts: inventory decrement guarded by `count > 0`; `(from_id, idempotency_key)` unique.
- Realtime: `/ws`, auth in the first frame (no tokens in URLs), presence per user across devices, invisible status honoured. Clients send `activity` frames (in Minecraft, phone open, server if shared, holding phone); the backend never infers "in Minecraft" from a connection.
- Discovery (`discovery/`): search, suggestions, online and "recently met" lists over the same privacy rules as profiles (`UserService.view`: `discoverable`, `show_status`, `show_activity`, `share_server`, `show_mutuals`). `MinecraftController`: account linking through Mojang's `hasJoined` and the "nearby" mutual-sighting check.

## Physical phone: rendering and multiplayer
```
 keys/clicks -> HeldPhoneController -> PhoneHold (states, progress) -> PhoneScreen when opening finishes
 first person: HeldItemRendererMixin -> PhoneLayer (PhoneMesh body + LiveScreen: the real phone screen)
 third person: PhoneFeatureRenderer (+ BipedEntityModelMixin arm pose)
 others' phones: server companion relay (same server)  or  backend /minecraft/nearby (linked accounts, mutual sighting)
```
Friends, discovery, messages, notifications and calls never depend on the Minecraft server: they go through the PhoneOS backend, so players on different servers (or none) can find and talk to each other.

## Data flow: sending a message
Phone encrypts the text for the chat's group, creates a `clientId`, shows the bubble as "Sending...", POSTs the ciphertext. Server checks friendship/membership/blocks, stores with the next `seq`, returns it, then pushes `message.new` to every member's live sockets. The other phone shows a notification (or appends to the open chat, filling any sequence gap first). A retry with the same `clientId` returns the stored message without a second event.

## Data flow: a call
1. `POST /api/v1/calls`; the others get `call.incoming`. Answering opens `/voice` (sound) and, in a video call, one WebRTC link per person, whose signals go through `POST /calls/{id}/signal`.
2. Sound: microphone -> `VoiceProcessor` -> Opus -> SFrame (key from the chat's MLS group) -> backend -> the others. The backend can't decode it.
3. If everybody is on one Minecraft server with Simple Voice Chat and the companion, the companion first stops PhoneOS's own sound and then forms the private group, so nothing is heard twice.
4. After a lost connection the client asks for its active call and joins it again. With Redis the call itself survives a backend restart.
