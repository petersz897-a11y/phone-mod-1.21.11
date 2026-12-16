package dev.craftphone.backend;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Discovery, presence privacy, friend-request notices, Minecraft linking (against a fake Mojang session server)
 * and same-server "nearby" with mutual sightings.
 */
class DiscoveryFlowTest extends TwoUserFlowTest {
    /** serverId -> Minecraft name the fake Mojang saw "join" it. */
    static final Map<String, String> joined = new ConcurrentHashMap<>();
    static final Map<String, String> uuids = new ConcurrentHashMap<>();
    static final HttpServer mojang;

    static {
        try {
            mojang = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mojang.createContext("/session/minecraft/hasJoined", ex -> {
                Map<String, String> q = new java.util.HashMap<>();
                for (String kv : ex.getRequestURI().getRawQuery().split("&")) { String[] p = kv.split("=", 2); q.put(p[0], p[1]); }
                String name = q.get("username");
                if (name.equals(joined.get(q.get("serverId")))) {
                    String id = uuids.computeIfAbsent(name, n -> UUID.nameUUIDFromBytes(n.getBytes()).toString().replace("-", ""));
                    byte[] b = ("{\"id\":\"" + id + "\",\"name\":\"" + name + "\",\"properties\":[]}").getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(200, b.length);
                    ex.getResponseBody().write(b);
                } else {
                    ex.sendResponseHeaders(204, -1);
                }
                ex.close();
            });
            mojang.start();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("craftphone.mojang-session-url", () -> "http://127.0.0.1:" + mojang.getAddress().getPort());
    }

    @AfterAll static void stop() { mojang.stop(0); }

    record Live(WebSocket ws, BlockingQueue<JsonNode> events) {
        void send(String frame) throws Exception { ws.sendText(frame, true).get(5, TimeUnit.SECONDS); }
    }

    Live live(String token) throws Exception {
        BlockingQueue<JsonNode> q = new LinkedBlockingQueue<>();
        WebSocket ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {
            final StringBuilder buf = new StringBuilder();
            @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                buf.append(data);
                if (last) { q.add(json.readTree(buf.toString())); buf.setLength(0); }
                w.request(1);
                return null;
            }
        }).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"type\":\"auth\",\"token\":\"" + token + "\"}", true).get();
        next(q, "ready");
        return new Live(ws, q);
    }

    record U(long id, String name, String token) {}

    U user(String base) throws Exception {
        String n = unique(base);
        JsonNode r = register(n);
        return new U(r.path("user").path("id").asLong(), n, r.path("accessToken").asString());
    }

    void befriend(U a, U b) throws Exception {
        Res r = call("POST", "/api/v1/friends/requests", a.token(), "{\"userId\":" + b.id() + "}");
        assertEquals(201, r.status(), String.valueOf(r.body()));
        call("POST", "/api/v1/friends/requests/" + r.body().path("id").asLong() + "/accept", b.token(), null);
    }

    void patch(U u, String body) throws Exception {
        Res r = call("PATCH", "/api/v1/users/me", u.token(), body);
        assertEquals(200, r.status(), String.valueOf(r.body()));
    }

    JsonNode find(JsonNode list, long id) {
        for (JsonNode n : list) if (n.path("id").asLong() == id) return n;
        return null;
    }

    JsonNode view(U viewer, U target) throws Exception { return call("GET", "/api/v1/users/" + target.id(), viewer.token(), null).body(); }

    /** Waits for the backend to apply an activity frame (it is processed asynchronously). */
    void until(java.util.concurrent.Callable<Boolean> cond, String what) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) { if (cond.call()) return; Thread.sleep(50); }
        fail(what);
    }

    @Test
    void discoveryRespectsPrivacy() throws Exception {
        U alice = user("alice"), bob = user("bob"), carol = user("carol");

        JsonNode found = find(call("GET", "/api/v1/discover/search?q=" + bob.name().substring(0, 6), alice.token(), null).body(), bob.id());
        assertNotNull(found, "bob is findable by username prefix");
        assertEquals("none", found.path("relationship").asString());
        assertFalse(found.path("online").asBoolean(), "not connected");

        patch(bob, "{\"discoverable\":\"nobody\"}");
        assertNull(find(call("GET", "/api/v1/discover/search?q=" + bob.name(), alice.token(), null).body(), bob.id()), "hidden from strangers");
        patch(bob, "{\"discoverable\":\"friends_of_friends\"}");
        assertNull(find(call("GET", "/api/v1/discover/search?q=" + bob.name(), alice.token(), null).body(), bob.id()), "no mutual friend yet");
        befriend(alice, carol);
        befriend(carol, bob);
        found = find(call("GET", "/api/v1/discover/search?q=" + bob.name(), alice.token(), null).body(), bob.id());
        assertNotNull(found, "friend of a friend can find bob");
        assertEquals(1, found.path("mutualFriends").asLong());
        JsonNode mutuals = call("GET", "/api/v1/users/" + bob.id() + "/mutuals", alice.token(), null).body();
        assertEquals(carol.id(), mutuals.get(0).path("id").asLong());
        JsonNode suggested = find(call("GET", "/api/v1/discover/suggested", alice.token(), null).body(), bob.id());
        assertEquals("mutual", suggested.path("reason").asString(), "bob suggested through carol");
        patch(bob, "{\"showMutuals\":false}");
        assertEquals(0, call("GET", "/api/v1/users/" + bob.id() + "/mutuals", alice.token(), null).body().size(), "bob hides mutual friends");

        // Presence: connected is not the same as "in Minecraft", and strangers see nothing by default.
        Live bobLive = live(bob.token());
        JsonNode v = view(alice, bob);
        assertFalse(v.path("online").asBoolean(), "status is friends-only by default");
        assertEquals("offline", v.path("status").asString());
        patch(bob, "{\"showStatus\":\"everyone\"}");
        v = view(alice, bob);
        assertTrue(v.path("online").asBoolean());
        assertFalse(v.path("inMinecraft").asBoolean(), "connected to CraftPhone but not reported in a game");
        bobLive.send("{\"type\":\"activity\",\"inMinecraft\":true,\"phoneOpen\":false,\"server\":\"play.example.net\",\"holdingPhone\":true}");
        until(() -> view(alice, bob).path("inMinecraft").asBoolean(), "activity applied");
        v = view(alice, bob);
        assertTrue(v.path("server").isMissingNode(), "server hidden unless shared");
        assertNotNull(find(call("GET", "/api/v1/discover/online?filter=minecraft", alice.token(), null).body(), bob.id()), "in the 'playing Minecraft' list");
        assertNull(find(call("GET", "/api/v1/discover/online?filter=craftphone", alice.token(), null).body(), bob.id()), "phone not open");
        patch(bob, "{\"shareServer\":\"friends\"}");
        assertTrue(view(alice, bob).path("server").isMissingNode(), "alice is not a friend");
        assertEquals("play.example.net", view(carol, bob).path("server").asString(), "friend carol sees the server");
        patch(bob, "{\"showActivity\":false}");
        assertTrue(view(alice, bob).path("inMinecraft").isMissingNode(), "activity hidden");
        patch(bob, "{\"status\":\"invisible\"}");
        v = view(carol, bob);
        assertFalse(v.path("online").asBoolean(), "invisible looks offline even to friends");
        assertEquals("offline", v.path("status").asString());
        assertNull(find(call("GET", "/api/v1/discover/online", alice.token(), null).body(), bob.id()));
        assertEquals(400, call("PATCH", "/api/v1/users/me", bob.token(), "{\"showStatus\":\"aliens\"}").status());

        // Friend request notices: rejected, cancelled, accepted, removed.
        patch(bob, "{\"status\":\"online\",\"discoverable\":\"everyone\"}");
        Live aliceLive = live(alice.token());
        long req = call("POST", "/api/v1/friends/requests", alice.token(), "{\"userId\":" + bob.id() + "}").body().path("id").asLong();
        assertEquals(req, next(bobLive.events(), "friend.request").path("data").path("id").asLong());
        JsonNode out = call("GET", "/api/v1/friends/requests", alice.token(), null).body();
        assertEquals(bob.id(), out.path("outgoing").get(0).path("to").path("id").asLong(), "outgoing request listed");
        assertEquals(204, call("POST", "/api/v1/friends/requests/" + req + "/reject", bob.token(), null).status());
        assertEquals(bob.id(), next(aliceLive.events(), "friend.rejected").path("data").path("user").path("id").asLong());
        req = call("POST", "/api/v1/friends/requests", alice.token(), "{\"userId\":" + bob.id() + "}").body().path("id").asLong();
        assertEquals(204, call("DELETE", "/api/v1/friends/requests/" + req, alice.token(), null).status());
        assertEquals(req, next(bobLive.events(), "friend.cancelled").path("data").path("requestId").asLong());
        befriend(alice, bob);
        next(aliceLive.events(), "friend.accepted");
        assertEquals("friend", view(alice, bob).path("relationship").asString(), "now friends");
        assertEquals(204, call("DELETE", "/api/v1/friends/" + alice.id(), bob.token(), null).status());
        assertEquals(bob.id(), next(aliceLive.events(), "friend.removed").path("data").path("userId").asLong());

        // Blocking hides people from each other everywhere.
        call("POST", "/api/v1/blocks/" + alice.id(), bob.token(), null);
        assertNull(find(call("GET", "/api/v1/discover/search?q=" + bob.name(), alice.token(), null).body(), bob.id()));
        assertNull(find(call("GET", "/api/v1/discover/suggested", alice.token(), null).body(), bob.id()));
        assertEquals(404, call("GET", "/api/v1/users/" + bob.id() + "/mutuals", alice.token(), null).status());
        call("DELETE", "/api/v1/blocks/" + alice.id(), bob.token(), null);
        assertNotNull(find(call("GET", "/api/v1/discover/search?q=" + bob.name(), alice.token(), null).body(), bob.id()), "unblocked");
        bobLive.ws().abort();
        aliceLive.ws().abort();
    }

    String link(U u, String mcName, boolean reallyJoin) throws Exception {
        String serverId = call("POST", "/api/v1/minecraft/link/start", u.token(), null).body().path("serverId").asString();
        if (reallyJoin) joined.put(serverId, mcName);
        Res r = call("POST", "/api/v1/minecraft/link/verify", u.token(), "{\"serverId\":\"" + serverId + "\",\"username\":\"" + mcName + "\"}");
        return r.status() + ":" + (r.body() == null ? "" : r.body().path("minecraftUuid").asString(""));
    }

    @Test
    void minecraftLinkAndNearby() throws Exception {
        U alice = user("alice"), bob = user("bob"), carol = user("carol");
        String aliceMc = "Al" + alice.name().substring(alice.name().length() - 6), bobMc = "Bo" + bob.name().substring(bob.name().length() - 6);

        assertTrue(link(alice, aliceMc, false).startsWith("403"), "a typed name without Mojang's confirmation is refused");
        assertFalse(view(bob, alice).path("minecraftVerified").asBoolean());
        String aliceUuid = link(alice, aliceMc, true).substring(4);
        assertEquals(36, aliceUuid.length(), "verified link stores the Minecraft UUID");
        JsonNode v = view(bob, alice);
        assertTrue(v.path("minecraftVerified").asBoolean());
        assertEquals(aliceMc, v.path("minecraftName").asString());
        assertNotNull(find(call("GET", "/api/v1/discover/search?q=" + aliceMc.toLowerCase(), bob.token(), null).body(), alice.id()), "findable by Minecraft name");
        assertEquals(400, call("POST", "/api/v1/minecraft/link/verify", alice.token(), "{\"serverId\":\"x\",\"username\":\"" + aliceMc + "\"}").status(), "no challenge");
        String bobUuid = link(bob, bobMc, true).substring(4);

        Live bobLive = live(bob.token());
        bobLive.send("{\"type\":\"activity\",\"inMinecraft\":true,\"phoneOpen\":false,\"server\":null,\"holdingPhone\":true}");
        Thread.sleep(300);
        JsonNode r = call("POST", "/api/v1/minecraft/nearby", alice.token(), "{\"players\":[\"" + bobUuid + "\"]}").body();
        assertTrue(r.path("linked").asBoolean());
        assertEquals(0, r.path("players").size(), "bob has not seen alice yet: nothing revealed");
        r = call("POST", "/api/v1/minecraft/nearby", bob.token(), "{\"players\":[\"" + aliceUuid + "\"]}").body();
        assertFalse(r.path("players").path(aliceUuid).asBoolean(true), "alice is not holding her phone");
        r = call("POST", "/api/v1/minecraft/nearby", alice.token(), "{\"players\":[\"" + bobUuid + "\"]}").body();
        assertTrue(r.path("players").path(bobUuid).asBoolean(), "both see each other: bob's phone is visible to alice");
        assertNotNull(find(call("GET", "/api/v1/discover/encounters", alice.token(), null).body(), bob.id()), "recently met");
        assertEquals("met", find(call("GET", "/api/v1/discover/suggested", alice.token(), null).body(), bob.id()).path("reason").asString());

        r = call("POST", "/api/v1/minecraft/nearby", carol.token(), "{\"players\":[\"" + bobUuid + "\"]}").body();
        assertFalse(r.path("linked").asBoolean(), "unlinked accounts learn nothing");
        assertEquals(0, r.path("players").size());

        patch(bob, "{\"allowEncounters\":false}");
        assertNull(find(call("GET", "/api/v1/discover/encounters", alice.token(), null).body(), bob.id()), "bob opted out of 'recently met'");
        patch(bob, "{\"showHeldPhone\":false}");
        r = call("POST", "/api/v1/minecraft/nearby", alice.token(), "{\"players\":[\"" + bobUuid + "\"]}").body();
        assertEquals(0, r.path("players").size(), "bob hides his phone");

        // The newest proof wins: carol proves she owns alice's Minecraft account.
        assertEquals(aliceUuid, link(carol, aliceMc, true).substring(4));
        assertFalse(view(bob, alice).path("minecraftVerified").asBoolean(), "the link moved to carol");
        assertEquals(204, call("DELETE", "/api/v1/minecraft/link", carol.token(), null).status());
        assertFalse(view(bob, carol).path("minecraftVerified").asBoolean());
        bobLive.ws().abort();
    }

    @Test @Override void fullFlow() {}
    @Test @Override void validationAndErrorsUseTheEnvelope() {}
}
