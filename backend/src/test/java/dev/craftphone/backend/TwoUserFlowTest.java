package dev.craftphone.backend;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Two independent users over real HTTP and WebSocket: register, friend, chat live, idempotency, blocking, gifts, tokens. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TwoUserFlowTest {
    @LocalServerPort protected int port;
    @org.springframework.beans.factory.annotation.Autowired org.springframework.jdbc.core.simple.JdbcClient db;
    protected final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();

    record Res(int status, JsonNode body) {}

    Res call(String method, String path, String token, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()));
    }

    String unique(String base) { return base + UUID.randomUUID().toString().substring(0, 6).replace("-", ""); }

    JsonNode register(String name) throws Exception {
        Res r = call("POST", "/api/v1/auth/register", null, "{\"username\":\"" + name + "\",\"displayName\":\"" + name + "\",\"password\":\"correct horse battery\"}");
        assertEquals(201, r.status(), String.valueOf(r.body()));
        return r.body();
    }

    /** Opens a live connection and returns the queue of received events. */
    BlockingQueue<JsonNode> connect(String token) throws Exception {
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
        assertEquals("ready", next(q, "ready").path("type").asString());
        return q;
    }

    JsonNode next(BlockingQueue<JsonNode> q, String type) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            JsonNode n = q.poll(end - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            if (n != null && n.path("type").asString().equals(type)) return n;
        }
        fail("No '" + type + "' event within 5s");
        return null;
    }

    @Test
    void fullFlow() throws Exception {
        String alice = unique("alice"), bob = unique("bob");
        JsonNode a = register(alice), b = register(bob);
        String ta = a.path("accessToken").asString(), tb = b.path("accessToken").asString();
        long aliceId = a.path("user").path("id").asLong(), bobId = b.path("user").path("id").asLong();

        assertEquals(409, call("POST", "/api/v1/auth/register", null, "{\"username\":\"" + alice.toUpperCase() + "\",\"password\":\"another password\"}").status(), "usernames are case-insensitive unique");
        assertEquals(401, call("POST", "/api/v1/auth/login", null, "{\"username\":\"" + alice + "\",\"password\":\"wrong password\"}").status());
        assertEquals(401, call("GET", "/api/v1/friends", null, null).status(), "auth required");
        assertEquals(403, call("POST", "/api/v1/conversations/direct", ta, "{\"userId\":" + bobId + "}").status(), "strangers cannot chat");

        BlockingQueue<JsonNode> aliceEvents = connect(ta), bobEvents = connect(tb);

        // Friend request -> live event -> accept -> live event.
        assertEquals(bob, call("GET", "/api/v1/users/search?q=" + bob, ta, null).body().get(0).path("username").asString());
        assertEquals(201, call("POST", "/api/v1/friends/requests", ta, "{\"userId\":" + bobId + "}").status());
        JsonNode req = next(bobEvents, "friend.request");
        assertEquals(alice, req.path("data").path("from").path("username").asString());
        long reqId = req.path("data").path("id").asLong();
        assertEquals(200, call("POST", "/api/v1/friends/requests/" + reqId + "/accept", tb, null).status());
        next(aliceEvents, "friend.accepted");
        JsonNode friends = call("GET", "/api/v1/friends", ta, null).body();
        assertEquals(bobId, friends.get(0).path("user").path("id").asLong());
        assertTrue(friends.get(0).path("user").path("online").asBoolean(), "bob is connected, so online to his friend");

        // Direct chat, live delivery, ordering, idempotent retry.
        long conv = call("POST", "/api/v1/conversations/direct", ta, "{\"userId\":" + bobId + "}").body().path("id").asLong();
        assertEquals(conv, call("POST", "/api/v1/conversations/direct", tb, "{\"userId\":" + aliceId + "}").body().path("id").asLong(), "one direct chat per pair");
        String clientId = UUID.randomUUID().toString();
        String msg = "{\"clientId\":\"" + clientId + "\",\"body\":\"Want to go mining?\"}";
        JsonNode sent = call("POST", "/api/v1/conversations/" + conv + "/messages", ta, msg).body();
        assertEquals(1, sent.path("seq").asLong());
        JsonNode live = next(bobEvents, "message.new");
        assertEquals("Want to go mining?", live.path("data").path("body").asString());
        JsonNode retry = call("POST", "/api/v1/conversations/" + conv + "/messages", ta, msg).body();
        assertEquals(sent.path("id").asLong(), retry.path("id").asLong(), "same clientId returns the stored message");
        call("POST", "/api/v1/conversations/" + conv + "/messages", tb, "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"Sure!\"}");
        JsonNode history = call("GET", "/api/v1/conversations/" + conv + "/messages?limit=50", tb, null).body();
        assertEquals(2, history.size(), "duplicate was not stored");
        assertEquals(2, history.get(1).path("seq").asLong());
        assertEquals(1, call("GET", "/api/v1/conversations/" + conv + "/messages?after=1", ta, null).body().size(), "catch-up after a sequence");
        assertEquals(1, call("GET", "/api/v1/conversations", ta, null).body().get(0).path("unread").asLong(), "bob's reply unread for alice");

        // Privacy: a third user cannot read the conversation.
        String tc = register(unique("carol")).path("accessToken").asString();
        assertEquals(404, call("GET", "/api/v1/conversations/" + conv + "/messages", tc, null).status());

        // Edit and delete for everyone, delivered live.
        long mid = sent.path("id").asLong();
        assertEquals(403, call("PATCH", "/api/v1/messages/" + mid, tb, "{\"body\":\"hacked\"}").status(), "cannot edit others' messages");
        call("PATCH", "/api/v1/messages/" + mid, ta, "{\"body\":\"Want to go mining? (edited)\"}");
        assertTrue(next(bobEvents, "message.updated").path("data").path("body").asString().endsWith("(edited)"));
        assertTrue(call("DELETE", "/api/v1/messages/" + mid, ta, null).body().path("deleted").asBoolean());

        // Gifts: transfer, idempotency, ownership, live event.
        String key = UUID.randomUUID().toString();
        String gift = "{\"toUserId\":" + bobId + ",\"giftId\":\"crown\",\"message\":\"hi\",\"idempotencyKey\":\"" + key + "\"}";
        assertEquals(409, call("POST", "/api/v1/gifts/send", ta, gift).status(), "alice owns no crowns");
        String rose = "{\"toUserId\":" + bobId + ",\"giftId\":\"rose\",\"message\":\"for you\",\"idempotencyKey\":\"" + key + "\"}";
        assertEquals(200, call("POST", "/api/v1/gifts/send", ta, rose).status());
        assertEquals(200, call("POST", "/api/v1/gifts/send", ta, rose).status());
        assertEquals("Rose", next(bobEvents, "gift.received").path("data").path("giftName").asString());
        assertEquals(4, count(ta, "rose"), "retry did not send twice (5 - 1)");
        assertEquals(6, count(tb, "rose"));
        assertEquals(200, call("POST", "/api/v1/gifts/daily", ta, null).status());
        assertEquals(409, call("POST", "/api/v1/gifts/daily", ta, null).status(), "daily claim has a cooldown");

        // Blocking removes the friendship and stops messages and gifts.
        assertEquals(204, call("POST", "/api/v1/blocks/" + aliceId, tb, null).status());
        assertEquals(403, call("POST", "/api/v1/conversations/" + conv + "/messages", ta, "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"hello?\"}").status());
        assertEquals(404, call("POST", "/api/v1/friends/requests", ta, "{\"userId\":" + bobId + "}").status());

        // Refresh rotation and reuse detection.
        String refresh = a.path("refreshToken").asString();
        Res rotated = call("POST", "/api/v1/auth/refresh", null, "{\"refreshToken\":\"" + refresh + "\"}");
        assertEquals(200, rotated.status());
        db.sql("UPDATE sessions SET last_used = last_used - 200000 WHERE user_id = ?").param(aliceId).update(); // later than a lost answer would explain
        assertEquals(401, call("POST", "/api/v1/auth/refresh", null, "{\"refreshToken\":\"" + refresh + "\"}").status(), "old refresh token rejected");
        assertEquals(401, call("POST", "/api/v1/auth/refresh", null, "{\"refreshToken\":\"" + rotated.body().path("refreshToken").asString() + "\"}").status(),
                "reuse of a rotated token revoked the whole session");
        assertEquals(204, call("POST", "/api/v1/auth/logout", tb, null).status());
        assertEquals(401, call("GET", "/api/v1/users/me", tb, null).status(), "logged-out token is dead");
    }

    int count(String token, String gift) throws Exception {
        for (JsonNode i : call("GET", "/api/v1/gifts/inventory", token, null).body().path("items"))
            if (i.path("giftId").asString().equals(gift)) return i.path("count").asInt();
        return 0;
    }

    @Test
    void validationAndErrorsUseTheEnvelope() throws Exception {
        Res r = call("POST", "/api/v1/auth/register", null, "{\"username\":\"x\",\"password\":\"short\"}");
        assertEquals(400, r.status());
        assertEquals("invalid_request", r.body().path("error").path("code").asString());
        assertEquals(400, call("POST", "/api/v1/auth/login", null, "not json").status());
        String t = register(unique("dave")).path("accessToken").asString();
        assertEquals(400, call("POST", "/api/v1/conversations/1/messages", t, "{\"clientId\":\"x\",\"body\":\"" + "a".repeat(4001) + "\"}").status());
        assertEquals(404, call("GET", "/api/v1/users/999999", t, null).status());
    }
}
