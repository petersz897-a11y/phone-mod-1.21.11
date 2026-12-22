# Backend reliability: shared state, distributed presence, call recovery, conversation lifecycle

Branch `stream-backend` (main merged at acf66a9). Every result below comes from commands run on 2026-12-22 on the build
machine. **Docker is not installed there, so `docker compose up` was never run.** The compose file was only checked for
YAML syntax, and its backend healthcheck command was run by hand against a real backend process (see 5).

## Design in one paragraph
One interface, `shared/SharedState`, holds everything replicas must agree on: rate-limit counters, presence leases, live
call state and event fan-out. `InMemorySharedState` is used when `craftphone.redis.url` (env `CRAFTPHONE_REDIS_URL`) is
unset; `RedisSharedState` (Lettuce 7.8, managed by Spring Boot) is used when it is set. Both have the same semantics, and
the code above them (RateLimiter, Presence, CallService, VoiceRelay, CleanupJob) has one implementation that runs the same
way in both modes. Every Redis operation with more than one step is a Lua script, so it is atomic across replicas.

## 1. Rate limits are per instance
- **Root cause:** `RateLimiter` kept a sliding window in a `ConcurrentHashMap`, so each replica counted on its own.
- **Fix:** `RateLimiter.check(key, limit, windowMs)` (same signature) now calls `SharedState.hit`: INCR, plus PEXPIRE on
  the first hit, in one Lua script. This is a fixed window that starts at a key's first hit, so up to 2x the limit can
  pass across a window boundary. If Redis cannot be reached, the request is **allowed** and a WARN is logged. That is a
  deliberate choice: a Redis outage should not lock every user out.
- **Files:** `common/RateLimiter.java`, `shared/*`.
- **Tests:** `MultiInstanceTest.rateLimitsAreGlobal`: 5 messages are spread over instances 1 and 2 (limit 5 per 10 s),
  then the 6th is refused with 429 on both instances. Passes.

## 2. Presence exists only on one instance
- **Root cause:** sockets, "online" state and activity lived in maps inside one process.
- **Fix (`realtime/Presence.java`, public API unchanged: `send/sendAll/isConnected/activity/setActivity/connectedUsers/closeAll`):**
  - Each socket has a lease in `cp:presence:{uid}` (a ZSET of `instanceId/sessionId` -> expiry). A heartbeat renews it
    every lease/3 (lease defaults to 30 s, set with `craftphone.presence.lease-ms`). A user is online while any lease is
    live on any replica, so several devices work.
  - `cp:online` indexes online users for `connectedUsers()`. When a replica dies, its leases simply run out. One live
    replica claims each expired user (the claim is atomic and succeeds for exactly one caller), checks that the user is
    really gone, and fires `onExpired`. `RealtimeHandler` then sends the usual offline `presence` event, so a user is
    never "online forever".
  - Activity is stored in `cp:activity:{uid}`. It is cleared when the last session closes, when a lease expires, and
    when a fresh first session starts.
  - Events are published once to `cp:events` (`E <ids>\n<json>`). Every replica, the sender included, receives each frame
    once and delivers it to its own sockets only, so each socket gets each event exactly once. `closeAll` publishes
    `C <uid>`, which closes that user's sockets on every replica.
- **Files:** `realtime/Presence.java`, `realtime/RealtimeHandler.java` (dropped `CallService.userWentOffline`; offline
  calls are now handled by the call sweeper).
- **Tests:** `MultiInstanceTest.presenceActivityAndMultiDeviceAcrossInstances` and
  `messageThroughOneInstanceReachesTheOtherExactlyOnce`, both pass:
  - presence and activity reported on instance 1 are visible through instance 2;
  - with one device on each instance, closing one keeps the user online for longer than a lease, and closing both sends
    an offline event and shows them offline on both instances;
  - a message sent through instance 1 reaches the receiver's socket on instance 2 exactly once, the receiver's second
    socket on instance 1 exactly once, and the sender's socket once.

## 3. Live calls die with the instance that holds them
- **Root cause:** the `Call` objects lived in a map inside one process, and ring timeouts and offline handling were local
  timers.
- **Fix (`calls/CallService.java`, REST/WS contract unchanged):**
  - The logical call is an immutable `CallState` record stored as JSON at `cp:call:{id}`, with a TTL of 300 s
    (`craftphone.calls.state-ttl-seconds`). It holds id, conversation, starter, direct, **video, per-call participant
    limit** (both from main's video calls), creation time, ring deadline, answer time, ended, invited, joined, muted,
    and `away` (when each joined user was last seen offline).
  - Every change is a pure function applied with compare-and-set (Lua) and retried on conflict. A participant list can
    never get a duplicate, and two replicas never overwrite each other's change. Joining a call you are already in
    returns it unchanged; that is how clients rejoin.
  - One call per conversation even under concurrent starts on two replicas: `cp:call-conv:{conv}` is taken as a lock
    (SET NX `pending`) before the history row is written.
  - A sweeper runs every second (`craftphone.calls.sweep-ms`) on one replica per tick, chosen by a SET NX lock. It ends
    unanswered calls after the ring deadline ("missed"). It records joined users who are offline in `away` and removes
    them after a grace period (20 s, `craftphone.calls.offline-grace-seconds`), so abandoned sessions expire. It
    refreshes the TTL of running calls. If a call's state is gone (every replica was down longer than the TTL, or Redis
    lost it), it closes the history row as `failed`.
  - `end()` runs once: only the replica whose CAS marks the call ended writes history, sends `call.ended` and deletes
    the keys.
  - The participant-limit check uses the call's own `limit`, as on main. `RtcController.signal` uses `isJoined`, which
    reads fresh state on every call.
- **Media (`calls/VoiceRelay.java`):** sockets stay on the replica they connected to. Each packet is also published
  once on `cp:audio` (`[origin][callId][sender][seq][opus]`) and every other replica forwards it to its own sockets, so
  participants on different replicas hear each other. Leave and end tell every replica's relay to close sockets
  (`cp:voice-ctl`). The per-packet mute/joined check reads a local cache that is at most 500 ms old, so a mute made on
  another replica takes effect within half a second.
  **After a restart, media is interrupted, not handed over seamlessly:** the client's /voice socket reconnects, with
  backoff starting at 0.5 s, and audio resumes. In the test this took under a second; real networks will vary.
- **Client (`client-mod/voice/CallRecovery.java` (new), small hooks in `CallManager` and `VoiceConnection`):** when the
  /ws "ready" frame comes back, or when /voice drops (throttled to once per 3 s), the client calls
  `GET /api/v1/calls/active`. If the call is gone it resets. If the server still lists us as a participant it keeps
  going. If the server dropped us but we were in the call, it calls `POST /calls/{id}/join` with the same id. A call that
  is only ringing for us is never answered automatically. Video (WebRTC) is peer-to-peer, so it does not pass through
  the backend. Re-sending signalling after the backend restarts is not covered by this stream.
- **Tests:** `MultiInstanceTest.callSurvivesAbruptLossOfAnInstance`, passes (about 16 s). The steps:
  1. A calls B through instance 1 with `video:true`. The ring reaches B on instance 2, and B answers through instance 2.
  2. Audio from A (/voice on instance 1) reaches B (/voice on instance 2).
  3. Instance 1 is killed. Its Redis client is shut down first, so none of its shutdown cleanup reaches the shared state;
     then the context is closed. B gets the offline event for A from instance 2's lease sweeper.
  4. A reconnects to instance 2. `/calls/active` lists the same call id with `video:true`. Rejoining leaves 2
     participants (no duplicate), and audio flows again.
  5. After the grace period both participants are still in the call.
  6. A freshly started instance serves the same call.
  7. When B goes away for good, the call ends with "ended" after the grace period (asserted to take at least 4 s).
  - `CallRecoveryTest` (client): decision table and throttle, 2/2 pass.
  - **Limit of the crash test:** closing a Spring context in-JVM is not `kill -9`. Tomcat still closes the sockets and
    sends close frames. Cutting the Redis connection first makes the shared state look as it would after a crash, but
    a real process kill was not tested (it needs Docker or a separate JVM).

## 4. Conversations outlive their members
- **Root cause:** deleting an account cascaded the memberships, so a group whose members were all deleted stayed as an
  empty row, and a group whose owner left had no owner.
- **Fix:**
  - `chat/ConversationLifecycle`: `deleteUser` runs in the caller's transaction (`AuthController.deleteAccount` is
    `@Transactional`). It deletes the user, which cascades memberships and that user's own messages as before. It then
    deletes any of their conversations left with no members, together with their messages and call history. A group
    that lost its owner promotes the longest-standing admin, otherwise the longest-standing member. The other members
    keep the conversation and their history.
  - `ChatController.removeMember` (leaving a group) uses the same logic and is now `@Transactional`.
  - Before deleting, `CallService.removeUser` takes the user out of live calls.
- **Scheduled cleanup:** `maintenance/CleanupJob` runs every hour (`craftphone.cleanup.interval-ms`) on one replica,
  chosen by a lock. It is idempotent and handles: orphaned memberships (only possible if foreign keys were bypassed),
  ownerless groups, empty conversations, friend requests older than 90 days, and call rows still ringing or active
  whose call is not live anywhere and that are older than 2 minutes (closed as `failed`). `@EnableScheduling` was added
  on `CraftPhoneBackend`.
- **Migration:** `V4__lifecycle.sql` adds two indexes (`friend_requests(created_at)` and `calls(status, created_at)`).
  V1 to V3 are untouched.
- **Tests:** both pass.
  - `MultiInstanceTest.accountDeletionKeepsOthersConversationsAndRemovesEmptyGroups`: when the owner is deleted, the
    group stays with its history and gets a new owner, and the direct chat stays for the other person. Once its last
    member is gone, the direct chat is deleted. When all members are deleted, the group and its messages are gone.
  - `cleanupJobRepairsLeftoversAndIsIdempotent`: the first run fixes each kind of leftover. A second run returns
    `Result(0,0,0,0,0)`.

## 5. Deployment (`deployment/docker-compose.yml`, `backend/Dockerfile`, `.env.example`)
- **Services:** `redis` (redis:7-alpine, AOF persistence, password, not published to the host), healthchecks for
  db/redis/backend, `depends_on: service_healthy` for db and redis, `restart: unless-stopped` everywhere.
- **Second replica:** `backend-2` runs under the `replicas` profile on `BACKEND2_PORT`.
- **Readiness:** the backend sets `MANAGEMENT_ENDPOINT_HEALTH_GROUP_READINESS_INCLUDE=readinessState,db,redis`. In
  `application.yml` the default readiness group is `readinessState,db`, because a group naming a missing `redis`
  contributor would fail startup in single-instance mode. The `redis` health indicator exists only when Redis is
  configured.
- **Healthcheck:** it uses bash `/dev/tcp`, because the JRE image may not contain curl or wget. The same check is now in
  the Dockerfile; it previously used wget, which was never verified.
- **Verified without Docker:**
  - `yaml.safe_load` parses the file: 4 services, `backend-2` in the `replicas` profile, `depends_on` set as intended.
  - The bootJar was run on port 18101 with `CRAFTPHONE_REDIS_URL` pointing at a standalone jedis-mock and the compose
    readiness env var set:
    - `/actuator/health/readiness` returned `{"status":"UP"}` and the exact compose healthcheck command exited 0;
    - after the mock Redis was stopped, readiness returned HTTP 503 `{"status":"DOWN"}`, the healthcheck exited 1, and
      liveness was still 200.
  - Both processes I started were stopped by PID afterwards.
- **Not verified:** `docker compose config/up/ps`, image builds, postgres and redis containers, the second replica under
  compose, `docker compose restart`, and `docker kill`. **None of these were run** (`docker: command not found`).

## Test results (2026-12-22, actual)
| Command | Result |
|---|---|
| `cd backend; ./gradlew test` | BUILD SUCCESSFUL, 29 tests, 0 failures: CallFlowTest 4, DiscoveryFlowTest 4, MultiInstanceTest 6, PostgresFlowTest 2, TwoUserFlowTest 2, VideoSignalTest 5, SharedStateTest 6 |
| `cd client-mod; ./gradlew compileJava compileGametestJava test` | BUILD SUCCESSFUL, 95 tests, 0 failures, 1 skipped (RealCameraTest, no camera, already skipped on main), incl. new CallRecoveryTest 2/2 |
| `SharedStateTest` | the same contract run against in-memory and against Redis (jedis-mock 1.1.22 via Lettuce): INCR/PEXPIRE, SET NX PX, CAS, ZSET leases, claim, pub/sub, PING. jedis-mock supports every command and the Lua scripts used here. |
| Negative check | with `craftphone.redis.url` emptied, so both instances use in-memory state, 5 of the 6 `MultiInstanceTest` tests fail as they should. Only the cleanup test does not depend on sharing. The change was reverted before committing. |

The existing tests (TwoUserFlowTest, PostgresFlowTest, CallFlowTest, DiscoveryFlowTest, VideoSignalTest) run in
single-instance mode (no Redis URL) and still pass. The live Minecraft game tests (`runClientGameTest`) were **not** run
in this stream.

## Remaining limits
- **Event delivery:** pub/sub is fire-and-forget. If Redis or a replica's subscription drops, events are lost; clients
  catch up from the database after reconnecting, as before.
- **Redis is a single point of failure:**
  - while it is down, presence writes fail (sockets cannot register), rate limits are skipped, and calls cannot start;
  - the readiness probe goes DOWN, so a load balancer stops routing;
  - there is no Sentinel or Cluster configuration.
- **Redis state survives a Redis restart only through AOF.** Without it, live calls are closed as `failed` by the
  sweeper or the cleanup job.
- **Audio bridge:** every replica receives every call's audio. That is fine for a few replicas; past that, use one
  channel per call.
- **Load:** `/calls/active` and the sweepers scan all live calls, which is fine up to a few thousand concurrent calls.
  `isConnected` costs one Redis read when the user is not on the local replica.
- **Crash test:** see 3. A real process kill and network partitions were not tested. Clock skew between replicas shifts
  lease expiry by the skew, so run NTP.
- **Account deletion:** it still deletes the user's own messages (existing privacy behaviour); others keep everything
  else. If you want "others keep the deleted user's messages too", that is a product decision and needs a schema change
  (nullable `sender_id`).
- **No reconnection token:** a rejoin is authorised by the normal access token plus invitation to the call.

## Notes for the integrator
- **New dependencies:**
  - `io.lettuce:lettuce-core` (version managed by Boot) as an implementation dependency; it only connects when the URL
    is set;
  - `com.github.fppt:jedis-mock:1.1.22` as a test dependency.
- **Changed constructors (Spring-managed only):**
  - `Presence(JsonMapper, SharedState, leaseMs)`
  - `CallService(..., SharedState, JsonMapper, ttl, grace, sweepMs)`
  - `VoiceRelay(..., SharedState)`
  - `RealtimeHandler` (no CallService)
  - `AuthController` and `ChatController` (+ `ConversationLifecycle`)
- **Removed:** `CallService.isMuted`, `setRelay` and `userWentOffline`, replaced by `canSpeak`, pub/sub control and the
  sweeper. Nothing outside `calls/` and `realtime/` used them.
- **Config, all optional:**
  - `craftphone.redis.url`
  - `craftphone.presence.lease-ms`
  - `craftphone.calls.{state-ttl-seconds,offline-grace-seconds,sweep-ms}`
  - `craftphone.cleanup.{interval-ms,initial-delay-ms}`
- **Shared docs not edited (per the brief):** KNOWN_ISSUES "live call state is held in memory", "rate limiter and
  presence are per instance" and "empty group conversations remain" can now be updated. SECURITY "rate limits are per
  backend instance" too: state that limits fail open when Redis is down. TESTING can list the new suites, and
  DEPLOYMENT the redis service and `REDIS_PASSWORD`.
- **REST/WS contracts:** unchanged. Nothing removed, and no new fields beyond main's `video`.

## Live check: backend killed during a call (2026-12-23)
`client-mod/restart-test.sh <work dir> -PskipVideo`: two real Minecraft clients in an audio call, backend process killed with `kill -9`, new process ready 8 s later (same H2 file, Redis stand-in jedis-mock kept running). Client A 346 checks, client B 24, 0 failed. Both returned to the same call id with two participants; audio was back 7.7 s (A) and 1.1 s (B) after each client had reconnected. Not covered: a real Redis server, Docker Compose, a video call during the restart (only covered by the two-instance backend test).

Review changes: the call's route key (Simple Voice Chat) is part of the shared call state; if Redis is unreachable, rate limits are counted per instance instead of being switched off.
