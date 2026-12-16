# Decisions

| Date | Decision | Why |
|---|---|---|
| 2026-12-16 | Minecraft 1.21.11, Yarn `1.21.11+build.6`, Loader 0.20.1, Loom 1.16.1, Fabric API 0.141.6+1.21.11, Gradle 9.4.0 | Same set already builds and runs 1.21.11 client game tests on this machine. |
| 2026-12-16 | Spring Boot 4.2.0 (current release), Java 21 | Maintained line; Jackson 3 and modular starters. |
| 2026-12-16 | JdbcClient + hand-written SQL instead of JPA | Small schema, explicit transactions and locking for ordering and gift transfers. |
| 2026-12-16 | Opaque tokens hashed in the DB instead of JWT | Instant revocation, no signing keys to manage, no JWT library. |
| 2026-12-16 | H2 (PostgreSQL mode) for zero-setup local runs; PostgreSQL 17 for production; tests run on both (embedded Postgres) | Users can try the backend with one `java -jar`; production uses Postgres; SQL is verified on both. |
| 2026-12-16 | Immediate-mode UI toolkit drawn with DrawContext fills | One layout pass per frame, no widget trees, cheap when closed, works in 1.21.11's new GUI render pipeline. |
| 2026-12-16 | Web apps open the official site in the system browser | No embedded browser yet (see KNOWN_ISSUES). This is the supported fallback the brief requires; no scraping. |
| 2026-12-16 | Messages only between friends; groups only of friends | Simple anti-spam rule enforced server-side. |
| 2026-12-16 | Gifts are free cosmetics with a daily claim; no money, no random rewards | Per brief; avoids payments and gambling mechanics. |
| 2026-12-16 | Voice: Opus (Concentus, pure Java, BSD) relayed by the backend over WSS, not peer-to-peer WebRTC | No native code in the game process (crash risk), works through any NAT/firewall without STUN/TURN, same codec WebRTC uses. Costs: server bandwidth (~24 kbps per speaker per listener) and no echo cancellation yet. webrtc-java 1.0.2 (Nov 2026) remains the candidate for AEC. |
| 2026-12-16 | Held phone is client-side by default; the server companion is the same jar (environment `*`) | A registered item needs the server to know it, so on ordinary servers the phone is a client-side cosmetic held "in" the hand (the real item stays usable in the other hand when using the off-hand option). Installing the jar on a server turns on the real `craftphone:phone` item and the held-phone relay. One jar avoids version skew between client and companion. |
| 2026-12-16 | Held screen drawn from a snapshot, not the live GUI | Rendering the whole GUI into a texture every frame is costly and needs an off-screen target; a small painter using the same theme colours, app glyphs and OS state draws lock/home/app/call/always-on screens with ~50 quads. Screen rects are opaque (alpha pre-blended) because translucent layers can be drawn before the solid bezel. |
| 2026-12-16 | Default open key M instead of P | P is vanilla Minecraft's Social Interactions key. H, G and Left Alt are unused by vanilla. |
| 2026-12-16 | Minecraft linking through Mojang's server-join check | Same proof an online-mode server uses; no Microsoft OAuth app registration needed; the game's login is used only to call Mojang, never sent to CraftPhone. Typed names are never shown as verified. |
| 2026-12-16 | Other players' phones without the companion: mutual sighting | The backend only answers "is X holding a phone" when both linked players report seeing each other within 2 minutes, so nobody can probe arbitrary Minecraft UUIDs to find CraftPhone users. |
| 2026-12-16 | Echo cancellation written in pure Java (partitioned-block frequency-domain adaptive filter, Speex-MDF-style two-filter design, energy-envelope delay estimator, scalar residual suppressor) instead of WebRTC APM via webrtc-java | Keeps the no-native-code rule and the ~650 KB jar; testable in unit tests with simulated rooms. Cost: no nonlinear-distortion modelling or per-band suppression like WebRTC AEC3, so cheap or overdriven speakers leave more residual echo. Revisit with webrtc-java in a helper process if real-world reports say so. |
| 2026-12-16 | Encryption in transit (TLS via reverse proxy) + server storage; not end-to-end | E2E not implemented, so not claimed. |
