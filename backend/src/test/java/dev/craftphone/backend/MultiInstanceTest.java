package dev.craftphone.backend;

import com.github.fppt.jedismock.RedisServer;
import dev.craftphone.backend.maintenance.CleanupJob;
import dev.craftphone.backend.shared.SharedState;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Two (at times three) real backend instances in one JVM, each a full Spring context on its own port, sharing one Redis
 * (jedis-mock, a Redis-protocol server written in Java) and one PostgreSQL 17 (embedded binaries). Clients talk to
 * whichever instance the test picks, as a load balancer would spread them.
 */
class MultiInstanceTest {
    private static RedisServer redis;
    private static EmbeddedPostgres pg;
    private static ConfigurableApplicationContext app1, app2;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    record Res(int status, JsonNode body) {}

    record Conn(WebSocket ws, BlockingQueue<JsonNode> events) {}

    record Voice(WebSocket ws, BlockingQueue<ByteBuffer> packets, BlockingQueue<String> text) {}

    @BeforeAll
    static void startAll() throws Exception {
        redis = RedisServer.newRedisServer();
        redis.start();
        pg = EmbeddedPostgres.builder().start();
        app1 = startInstance();
        app2 = startInstance();
    }

    @AfterAll
    static void stopAll() throws Exception {
        for (ConfigurableApplicationContext c : new ConfigurableApplicationContext[]{app1, app2}) if (c != null && c.isActive()) c.close();
        if (pg != null) pg.close();
        if (redis != null) redis.stop();
    }

    static ConfigurableApplicationContext startInstance() {
        return new SpringApplicationBuilder(CraftPhoneBackend.class).run(
                "--server.port=0",
                "--spring.datasource.url=" + pg.getJdbcUrl("postgres", "postgres"),
                "--spring.datasource.username=postgres",
                "--spring.datasource.password=",
                "--craftphone.redis.url=" + System.getenv().getOrDefault("TEST_REDIS", "redis://" + redis.getHost() + ":" + redis.getBindPort()), // a real one in the GitHub workflow
                "--craftphone.presence.lease-ms=1500",
                "--craftphone.calls.sweep-ms=200",
                "--craftphone.calls.offline-grace-seconds=6",
                "--craftphone.auth-attempts-per-minute=1000",
                "--craftphone.messages-per-ten-seconds=5",
                "--spring.main.banner-mode=off");
    }

    static int port(ConfigurableApplicationContext c) { return ((WebServerApplicationContext) c).getWebServer().getPort(); }

    // ---- client helpers ----

    Res call(ConfigurableApplicationContext app, String method, String path, String token, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port(app) + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()));
    }

    record User(long id, String token, String name) {}

    User register(ConfigurableApplicationContext app, String base) throws Exception {
        String name = base + UUID.randomUUID().toString().substring(0, 6);
        Res r = call(app, "POST", "/api/v1/auth/register", null, "{\"username\":\"" + name + "\",\"password\":\"correct horse battery\"}");
        assertEquals(201, r.status(), String.valueOf(r.body()));
        return new User(r.body().path("user").path("id").asLong(), r.body().path("accessToken").asString(), name);
    }

    Conn connect(ConfigurableApplicationContext app, User u) throws Exception {
        BlockingQueue<JsonNode> q = new LinkedBlockingQueue<>();
        WebSocket ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port(app) + "/ws"), new WebSocket.Listener() {
            final StringBuilder buf = new StringBuilder();
            @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                buf.append(data);
                if (last) { q.add(json.readTree(buf.toString())); buf.setLength(0); }
                w.request(1);
                return null;
            }
            @Override public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
                q.add(json.readTree("{\"type\":\"closed\"}"));
                return null;
            }
            @Override public void onError(WebSocket w, Throwable error) { q.add(json.readTree("{\"type\":\"closed\"}")); }
        }).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"type\":\"auth\",\"token\":\"" + u.token() + "\"}", true).get();
        next(q, "ready");
        return new Conn(ws, q);
    }

    Voice voice(ConfigurableApplicationContext app, User u, long callId) throws Exception {
        BlockingQueue<ByteBuffer> q = new LinkedBlockingQueue<>();
        BlockingQueue<String> t = new LinkedBlockingQueue<>();
        WebSocket ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port(app) + "/voice"), new WebSocket.Listener() {
            @Override public CompletionStage<?> onBinary(WebSocket w, ByteBuffer data, boolean last) {
                ByteBuffer copy = ByteBuffer.allocate(data.remaining()); copy.put(data).flip(); q.add(copy); w.request(1); return null;
            }
            @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) { t.add(data.toString()); w.request(1); return null; }
            @Override public CompletionStage<?> onClose(WebSocket w, int code, String reason) { t.add("closed:" + code); return null; }
        }).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"type\":\"auth\",\"token\":\"" + u.token() + "\",\"callId\":" + callId + "}", true).get();
        assertEquals("{\"type\":\"ready\"}", t.poll(5, TimeUnit.SECONDS));
        return new Voice(ws, q, t);
    }

    static ByteBuffer packet(int seq, byte fill) {
        ByteBuffer b = ByteBuffer.allocate(2 + 40);
        b.putShort((short) seq);
        for (int i = 0; i < 40; i++) b.put(fill);
        return b.flip();
    }

    JsonNode next(BlockingQueue<JsonNode> q, String type) throws InterruptedException {
        long end = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < end) {
            JsonNode n = q.poll(end - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            if (n != null && n.path("type").asString().equals(type)) return n;
        }
        fail("No '" + type + "' event within 8s");
        return null;
    }

    /** Events of this type arriving within the window. */
    List<JsonNode> drain(BlockingQueue<JsonNode> q, String type, long ms) throws InterruptedException {
        List<JsonNode> out = new ArrayList<>();
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            JsonNode n = q.poll(Math.max(1, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            if (n != null && n.path("type").asString().equals(type)) out.add(n);
        }
        return out;
    }

    static void eventually(String what, BooleanSupplier cond) throws InterruptedException {
        long end = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < end) { if (cond.getAsBoolean()) return; Thread.sleep(100); }
        fail("Timed out waiting until " + what);
    }

    /** a (via appA) sends a request; b (connected, via appB) accepts it. */
    void befriend(ConfigurableApplicationContext appA, User a, ConfigurableApplicationContext appB, User b, Conn bConn) throws Exception {
        assertEquals(2, call(appA, "POST", "/api/v1/friends/requests", a.token(), "{\"userId\":" + b.id() + "}").status() / 100);
        long req = next(bConn.events(), "friend.request").path("data").path("id").asLong();
        assertEquals(2, call(appB, "POST", "/api/v1/friends/requests/" + req + "/accept", b.token(), null).status() / 100);
    }

    boolean friendOnline(ConfigurableApplicationContext app, User viewer, long friendId) {
        try {
            for (JsonNode f : call(app, "GET", "/api/v1/friends", viewer.token(), null).body())
                if (f.path("user").path("id").asLong() == friendId) return f.path("user").path("online").asBoolean();
            return false;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    long direct(ConfigurableApplicationContext app, User a, User b) throws Exception {
        return call(app, "POST", "/api/v1/conversations/direct", a.token(), "{\"userId\":" + b.id() + "}").body().path("id").asLong();
    }

    Res send(ConfigurableApplicationContext app, User u, long conv, String text) throws Exception {
        return call(app, "POST", "/api/v1/conversations/" + conv + "/messages", u.token(),
                "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"" + text + "\"}");
    }

    // ---- tests ----

    /** Two members on different instances: one commit per epoch, no key package twice, and both hear about the change. */
    @Test
    void encryptionKeysStayConsistentAcrossInstances() throws Exception {
        User a = register(app1, "ann"), b = register(app2, "ben");
        Conn ca = connect(app1, a), cb = connect(app2, b);
        befriend(app1, a, app2, b, cb);
        long conv = direct(app1, a, b);
        String da = UUID.randomUUID().toString(), dbb = UUID.randomUUID().toString();
        StringBuilder packages = new StringBuilder();
        for (int i = 0; i < 10; i++) packages.append(i == 0 ? "" : ",").append('"').append(b64("one-time " + i)).append('"');
        assertEquals(200, call(app1, "PUT", "/api/v1/e2ee/device", a.token(), device(da, "")).status());
        assertEquals(200, call(app2, "PUT", "/api/v1/e2ee/device", b.token(), device(dbb, packages.toString())).status());
        String path = "/api/v1/e2ee/conversations/" + conv, roster = ",\"devices\":[\"" + da + "\",\"" + dbb + "\"]}";
        assertEquals(200, call(app1, "POST", path + "/commits", a.token(), "{\"generation\":0,\"epoch\":0,\"welcome\":\"" + b64("w") + "\"" + roster).status());
        assertEquals(conv, next(cb.events(), "e2ee.changed").path("data").path("conversationId").asLong());
        assertEquals(conv, next(ca.events(), "e2ee.changed").path("data").path("conversationId").asLong());

        java.util.Set<String> claimed = java.util.concurrent.ConcurrentHashMap.newKeySet();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            for (int epoch = 1; epoch <= 10; epoch++) {
                String commit = "{\"generation\":1,\"epoch\":" + epoch + ",\"commit\":\"" + b64("c") + "\"" + roster, claim = "{\"devices\":[\"" + dbb + "\"]}";
                var one = pool.submit(() -> call(app1, "POST", path + "/commits", a.token(), commit).status());
                var two = pool.submit(() -> call(app2, "POST", path + "/commits", b.token(), commit).status());
                var kp1 = pool.submit(() -> call(app1, "POST", path + "/key-packages", a.token(), claim).body().get(0).path("keyPackage").asString());
                assertEquals(609, one.get() + two.get(), "one 200 and one 409 for epoch " + epoch);
                assertTrue(claimed.add(kp1.get()), "a key package was handed out twice");
            }
        }
        assertEquals(10, claimed.size());
        assertEquals(b64("last"), call(app2, "POST", path + "/key-packages", a.token(), "{\"devices\":[\"" + dbb + "\"]}").body().get(0).path("keyPackage").asString());
    }

    private static String b64(String s) { return java.util.Base64.getEncoder().encodeToString(s.getBytes()); }

    private static String device(String id, String packages) {
        return "{\"deviceId\":\"" + id + "\",\"signatureKey\":\"" + b64(id) + "\",\"lastResort\":\"" + b64("last") + "\",\"keyPackages\":[" + packages + "]}";
    }

    @Test
    void presenceActivityAndMultiDeviceAcrossInstances() throws Exception {
        User a = register(app1, "pa"), b = register(app2, "pb");
        Conn a1 = connect(app1, a), b2 = connect(app2, b);
        befriend(app1, a, app2, b, b2);

        assertTrue(friendOnline(app2, b, a.id()), "A (on instance 1) is online as seen through instance 2");
        a1.ws().sendText("{\"type\":\"activity\",\"inMinecraft\":true,\"phoneOpen\":true}", true).get();
        eventually("A's activity is visible on instance 2", () -> {
            try {
                for (JsonNode f : call(app2, "GET", "/api/v1/friends", b.token(), null).body())
                    if (f.path("user").path("id").asLong() == a.id()) return f.path("user").path("inMinecraft").asBoolean();
            } catch (Exception e) { throw new IllegalStateException(e); }
            return false;
        });

        // Second device on the other instance; closing the first keeps A online.
        Conn a2 = connect(app2, a);
        a1.ws().sendClose(WebSocket.NORMAL_CLOSURE, "bye").get();
        Thread.sleep(2500); // longer than a lease: nothing may expire A while a session lives
        assertTrue(friendOnline(app1, b, a.id()), "one of two sessions closed: still online");
        assertTrue(friendOnline(app2, b, a.id()));

        a2.ws().sendClose(WebSocket.NORMAL_CLOSURE, "bye").get();
        JsonNode off = next(b2.events(), "presence");
        while (off.path("data").path("online").asBoolean()) off = next(b2.events(), "presence");
        assertEquals(a.id(), off.path("data").path("userId").asLong());
        assertFalse(friendOnline(app1, b, a.id()), "both sessions closed: offline on every instance");
        assertFalse(friendOnline(app2, b, a.id()));
    }

    @Test
    void messageThroughOneInstanceReachesTheOtherExactlyOnce() throws Exception {
        User a = register(app1, "ma"), b = register(app2, "mb");
        Conn a1 = connect(app1, a), b2 = connect(app2, b);
        befriend(app1, a, app2, b, b2);
        long conv = direct(app1, a, b);
        Conn b1 = connect(app1, b); // Ben's second device, on instance 1

        assertEquals(200, send(app1, a, conv, "hello across").status());
        List<JsonNode> onB2 = drain(b2.events(), "message.new", 1500);
        List<JsonNode> onB1 = drain(b1.events(), "message.new", 300);
        assertEquals(1, onB2.size(), "socket on instance 2 got it exactly once");
        assertEquals(1, onB1.size(), "socket on instance 1 got it exactly once");
        assertEquals("hello across", onB2.get(0).path("data").path("body").asString());
        assertEquals(1, drain(a1.events(), "message.new", 300).size(), "sender's own socket: once");
    }

    @Test
    void rateLimitsAreGlobal() throws Exception {
        User a = register(app1, "ra"), b = register(app2, "rb");
        Conn b2 = connect(app2, b);
        befriend(app1, a, app2, b, b2);
        long conv = direct(app1, a, b);
        // Limit is 5 messages per 10 s per user, counted across both instances.
        for (int i = 0; i < 5; i++) assertEquals(200, send(i % 2 == 0 ? app1 : app2, a, conv, "m" + i).status());
        assertEquals(429, send(app1, a, conv, "too many").status());
        assertEquals(429, send(app2, a, conv, "too many").status(), "the other instance knows too");
    }

    @Test
    void callSurvivesAbruptLossOfAnInstance() throws Exception {
        User a = register(app1, "ca"), b = register(app2, "cb");
        Conn a1 = connect(app1, a), b2 = connect(app2, b);
        befriend(app1, a, app2, b, b2);
        long conv = direct(app1, a, b);

        Res started = call(app1, "POST", "/api/v1/calls", a.token(), "{\"conversationId\":" + conv + ",\"video\":true}");
        assertEquals(201, started.status());
        long callId = started.body().path("id").asLong();
        assertEquals(callId, next(b2.events(), "call.incoming").path("data").path("id").asLong(), "ring crosses instances");
        assertEquals("active", call(app2, "POST", "/api/v1/calls/" + callId + "/join", b.token(), null).body().path("status").asString());
        String key1 = call(app1, "GET", "/api/v1/calls/" + callId + "/route-key", a.token(), null).body().path("key").asString();
        assertEquals(32, key1.length(), "route key present");
        assertEquals(key1, call(app2, "GET", "/api/v1/calls/" + callId + "/route-key", b.token(), null).body().path("key").asString(), "same call key from both instances");
        Voice av = voice(app1, a, callId), bv = voice(app2, b, callId);
        av.ws().sendBinary(packet(1, (byte) 7), true).get();
        ByteBuffer got = bv.packets().poll(5, TimeUnit.SECONDS);
        assertNotNull(got, "audio relayed between participants on different instances");
        assertEquals(a.id(), got.getLong());

        // Instance 1 dies: its Redis connection goes first, so none of its shutdown cleanup reaches the shared state.
        app1.getBean(SharedState.class).close();
        app1.close();
        next(a1.events(), "closed");

        // Its sessions expire on their own: B (on instance 2) is told A went offline.
        JsonNode off = next(b2.events(), "presence");
        while (off.path("data").path("online").asBoolean()) off = next(b2.events(), "presence");
        assertEquals(a.id(), off.path("data").path("userId").asLong());

        // A's client reconnects to instance 2, finds the same call and rejoins it.
        Conn a2 = connect(app2, a);
        JsonNode active = call(app2, "GET", "/api/v1/calls/active", a.token(), null).body();
        assertEquals(1, active.size());
        assertEquals(callId, active.get(0).path("id").asLong(), "same logical call");
        assertTrue(active.get(0).path("video").asBoolean(), "video flag survives");
        JsonNode rejoined = call(app2, "POST", "/api/v1/calls/" + callId + "/join", a.token(), null).body();
        assertEquals(2, rejoined.path("participants").size(), "no duplicate participant after rejoin");
        Voice av2 = voice(app2, a, callId);
        av2.ws().sendBinary(packet(2, (byte) 8), true).get();
        ByteBuffer again = bv.packets().poll(5, TimeUnit.SECONDS);
        assertNotNull(again, "audio flows again after reconnecting");
        assertEquals(a.id(), again.getLong());

        // Past the offline grace period nobody was dropped: A came back in time.
        Thread.sleep(7000);
        JsonNode still = call(app2, "GET", "/api/v1/calls/active", b.token(), null).body();
        assertEquals(1, still.size());
        assertEquals(2, still.get(0).path("participants").size());

        // A restarted instance serves the same call.
        app1 = startInstance();
        JsonNode viaRestarted = call(app1, "GET", "/api/v1/calls/active", b.token(), null).body();
        assertEquals(callId, viaRestarted.get(0).path("id").asLong());

        // A participant who never comes back is removed after the grace period; a 1:1 call then ends.
        b2.ws().sendClose(WebSocket.NORMAL_CLOSURE, "bye").get();
        bv.ws().sendClose(WebSocket.NORMAL_CLOSURE, "bye").get();
        long t0 = System.currentTimeMillis();
        assertEquals("ended", next(a2.events(), "call.ended").path("data").path("reason").asString());
        assertTrue(System.currentTimeMillis() - t0 >= 4000, "not before the grace period");
        assertEquals(0, call(app1, "GET", "/api/v1/calls/active", a.token(), null).body().size());
        av2.ws().abort();
    }

    @Test
    void accountDeletionKeepsOthersConversationsAndRemovesEmptyGroups() throws Exception {
        User a = register(app1, "ga"), b = register(app2, "gb"), c = register(app1, "gc");
        Conn aConn = connect(app1, a), bConn = connect(app2, b), cConn = connect(app1, c);
        befriend(app1, a, app2, b, bConn);
        befriend(app1, a, app1, c, cConn);
        long group = call(app1, "POST", "/api/v1/conversations/group", a.token(),
                "{\"name\":\"Crew\",\"memberIds\":[" + b.id() + "," + c.id() + "]}").body().path("id").asLong();
        assertEquals(200, send(app2, b, group, "from ben").status());
        assertEquals(200, send(app1, a, group, "from ann").status());
        long dm = direct(app1, a, b);
        assertEquals(200, send(app2, b, dm, "dm from ben").status());

        // Ann (the owner) deletes her account.
        assertEquals(204, call(app1, "DELETE", "/api/v1/auth/account", a.token(), "{\"password\":\"correct horse battery\"}").status());
        next(aConn.events(), "closed");
        JdbcClient db = app2.getBean(JdbcClient.class);
        JsonNode convs = call(app2, "GET", "/api/v1/conversations", b.token(), null).body();
        List<Long> ids = new ArrayList<>();
        convs.forEach(x -> ids.add(x.path("id").asLong()));
        assertTrue(ids.contains(group), "Ben keeps the group");
        assertTrue(ids.contains(dm), "Ben keeps the direct chat with the deleted user");
        JsonNode history = call(app2, "GET", "/api/v1/conversations/" + group + "/messages", b.token(), null).body();
        assertEquals("from ben", history.get(0).path("body").asString(), "Ben's history is kept");
        assertEquals(1, db.sql("SELECT COUNT(*) FROM conversation_members WHERE conversation_id = ? AND role = 'owner'").param(group).query(Long.class).single(),
                "the group got a new owner");
        assertEquals(2, db.sql("SELECT COUNT(*) FROM conversation_members WHERE conversation_id = ?").param(group).query(Long.class).single());

        // The other two delete theirs: the group is gone with its messages.
        assertEquals(204, call(app2, "DELETE", "/api/v1/auth/account", b.token(), "{\"password\":\"correct horse battery\"}").status());
        assertEquals(1, db.sql("SELECT COUNT(*) FROM conversations WHERE id = ?").param(group).query(Long.class).single(), "Cat is still in it");
        assertEquals(0, db.sql("SELECT COUNT(*) FROM conversations WHERE id = ?").param(dm).query(Long.class).single(), "nobody left in the direct chat");
        assertEquals(204, call(app1, "DELETE", "/api/v1/auth/account", c.token(), "{\"password\":\"correct horse battery\"}").status());
        assertEquals(0, db.sql("SELECT COUNT(*) FROM conversations WHERE id = ?").param(group).query(Long.class).single());
        assertEquals(0, db.sql("SELECT COUNT(*) FROM messages WHERE conversation_id = ?").param(group).query(Long.class).single());
    }

    @Test
    void cleanupJobRepairsLeftoversAndIsIdempotent() throws Exception {
        User a = register(app2, "ja"), b = register(app2, "jb"), c = register(app2, "jc");
        JdbcClient db = app2.getBean(JdbcClient.class);
        long now = System.currentTimeMillis(), old = now - TimeUnit.DAYS.toMillis(100);
        // Leftovers as data from before this fix (or from a bypassed code path) would look.
        db.sql("INSERT INTO conversations (type, name, created_at) VALUES ('group', 'Ghost town', ?)").param(old).update();
        long empty = db.sql("SELECT MAX(id) FROM conversations WHERE name = 'Ghost town'").query(Long.class).single();
        db.sql("INSERT INTO conversations (type, name, created_at) VALUES ('group', 'No owner', ?)").param(old).update();
        long ownerless = db.sql("SELECT MAX(id) FROM conversations WHERE name = 'No owner'").query(Long.class).single();
        db.sql("INSERT INTO conversation_members (conversation_id, user_id, role, joined_at) VALUES (?, ?, 'member', ?)").params(ownerless, a.id(), old).update();
        db.sql("INSERT INTO conversation_members (conversation_id, user_id, role, joined_at) VALUES (?, ?, 'admin', ?)").params(ownerless, b.id(), old + 1).update();
        db.sql("INSERT INTO friend_requests (from_id, to_id, created_at) VALUES (?, ?, ?)").params(a.id(), c.id(), old).update();
        db.sql("INSERT INTO friend_requests (from_id, to_id, created_at) VALUES (?, ?, ?)").params(b.id(), c.id(), now).update();
        db.sql("INSERT INTO calls (conversation_id, started_by, status, created_at, answered_at) VALUES (?, ?, 'active', ?, ?)")
                .params(ownerless, a.id(), now - 3_600_000, now - 3_590_000).update();
        long staleCall = db.sql("SELECT MAX(id) FROM calls WHERE conversation_id = ?").param(ownerless).query(Long.class).single();

        CleanupJob job = app2.getBean(CleanupJob.class);
        CleanupJob.Result first = job.run(System.currentTimeMillis());
        assertTrue(first.emptyConversations() >= 1 && first.ownersPromoted() >= 1 && first.friendRequests() >= 1 && first.staleCalls() >= 1, first.toString());
        assertEquals(0, db.sql("SELECT COUNT(*) FROM conversations WHERE id = ?").param(empty).query(Long.class).single());
        assertEquals("owner", db.sql("SELECT role FROM conversation_members WHERE conversation_id = ? AND user_id = ?").params(ownerless, b.id()).query(String.class).single(),
                "the admin becomes owner");
        assertEquals(1, db.sql("SELECT COUNT(*) FROM friend_requests WHERE to_id = ?").param(c.id()).query(Long.class).single(), "only the old request goes");
        assertEquals("failed", db.sql("SELECT end_reason FROM calls WHERE id = ?").param(staleCall).query(String.class).single());

        CleanupJob.Result second = job.run(System.currentTimeMillis());
        assertEquals(new CleanupJob.Result(0, 0, 0, 0, 0, 0, 0, 0), second, "running again changes nothing");
    }
}
