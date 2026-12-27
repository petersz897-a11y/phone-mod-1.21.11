package dev.craftphone.backend;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.WebSocket;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Bad connections, signed-out devices, limits, receipts and games between two players. */
class ReliabilityFlowTest extends TwoUserFlowTest {
    private String token(JsonNode user) { return user.path("accessToken").asString(); }
    private long id(JsonNode user) { return user.path("user").path("id").asLong(); }

    private void befriend(JsonNode a, JsonNode b) throws Exception {
        long req = call("POST", "/api/v1/friends/requests", token(a), "{\"userId\":" + id(b) + "}").body().path("id").asLong();
        assertEquals(200, call("POST", "/api/v1/friends/requests/" + req + "/accept", token(b), null).status());
    }

    private Res refresh(String t) throws Exception { return call("POST", "/api/v1/auth/refresh", null, "{\"refreshToken\":\"" + t + "\"}"); }

    /** Completes with the close code; frames sent by the test go in as they are. */
    private CompletableFuture<Integer> closed(String path, String... frames) throws Exception {
        CompletableFuture<Integer> code = new CompletableFuture<>();
        WebSocket ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + path), new WebSocket.Listener() {
            @Override public CompletionStage<?> onClose(WebSocket w, int c, String reason) { code.complete(c); return null; }
        }).get(5, TimeUnit.SECONDS);
        for (String f : frames) ws.sendText(f, true).get(5, TimeUnit.SECONDS);
        return code;
    }

    @Test
    void aLostRefreshAnswerDoesNotSignThePlayerOut() throws Exception {
        String first = register(unique("lost")).path("refreshToken").asString();
        assertEquals(200, refresh(first).status()); // pretend this answer never arrived
        Res again = refresh(first);
        assertEquals(200, again.status());
        assertEquals(200, refresh(first).status(), "even twice");
        assertEquals(200, refresh(refresh(first).body().path("refreshToken").asString()).status(), "and the newest one works");
    }

    @Test
    void changingThePasswordCutsTheOtherDevicesOffAtOnce() throws Exception {
        String name = unique("cut");
        JsonNode here = register(name);
        String there = call("POST", "/api/v1/auth/login", null, "{\"username\":\"" + name + "\",\"password\":\"correct horse battery\"}").body().path("accessToken").asString();
        var mine = closed("/ws", "{\"type\":\"auth\",\"token\":\"" + token(here) + "\"}");
        var stolen = closed("/ws", "{\"type\":\"auth\",\"token\":\"" + there + "\"}");
        Thread.sleep(500);
        assertEquals(204, call("POST", "/api/v1/auth/password", token(here), "{\"currentPassword\":\"correct horse battery\",\"newPassword\":\"a new password 1\"}").status());
        assertEquals(1000, stolen.get(5, TimeUnit.SECONDS));
        assertFalse(mine.isDone(), "the device that changed it stays connected");
        for (int i = 0; i < 4; i++) call("POST", "/api/v1/auth/password", token(here), "{\"currentPassword\":\"guess\",\"newPassword\":\"a new password 1\"}");
        assertEquals(429, call("POST", "/api/v1/auth/password", token(here), "{\"currentPassword\":\"guess\",\"newPassword\":\"a new password 1\"}").status(), "guessing is slowed down");
    }

    @Test
    void oddInputIsRefusedAndNotAnError() throws Exception {
        assertEquals(400, call("POST", "/api/v1/auth/register", null, "{\"username\":\"" + unique("jp") + "\",\"password\":\"" + "\u65e5".repeat(40) + "\"}").status(), "over bcrypt's 72 bytes");
        assertEquals(400, call("POST", "/api/v1/auth/login", null, "{\"username\":\"" + "x".repeat(5000) + "\",\"password\":\"y\"}").status());
        assertEquals(1008, closed("/voice").get(20, TimeUnit.SECONDS), "a voice connection that never signs in is dropped");
    }

    @Test
    void receiptsReachTheSenderUnlessTheReaderIsInvisible() throws Exception {
        JsonNode a = register(unique("sen")), b = register(unique("rec"));
        befriend(a, b);
        BlockingQueue<JsonNode> events = connect(token(a));
        long conv = call("POST", "/api/v1/conversations/direct", token(a), "{\"userId\":" + id(b) + "}").body().path("id").asLong();
        String path = "/api/v1/conversations/" + conv;
        call("POST", path + "/messages", token(a), "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"hi\"}");
        call("POST", path + "/read", token(b), "{\"seq\":999}");
        assertEquals(1, next(events, "receipt.delivered").path("data").path("seq").asLong());
        call("POST", path + "/messages", token(a), "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"new\"}");
        assertEquals(1, call("GET", "/api/v1/conversations", token(b), null).body().get(0).path("unread").asLong(), "reading \"up to 999\" did not mark later messages");
        db.sql("UPDATE users SET status = 'invisible' WHERE id = ?").param(id(b)).update();
        for (JsonNode m : call("GET", "/api/v1/conversations", token(a), null).body().get(0).path("members")) if (m.path("id").asLong() == id(b)) assertFalse(m.has("deliveredSeq"));
    }

    @Test
    void ticTacToeAndChessBetweenTwoPlayers() throws Exception {
        JsonNode a = register(unique("whi")), b = register(unique("bla")), c = register(unique("out"));
        assertEquals(403, call("POST", "/api/v1/games", token(a), "{\"type\":\"chess\",\"opponentId\":" + id(b) + "}").status(), "friends only");
        befriend(a, b);
        BlockingQueue<JsonNode> events = connect(token(b));
        long game = call("POST", "/api/v1/games", token(a), "{\"type\":\"tictactoe\",\"opponentId\":" + id(b) + "}").body().path("id").asLong();
        assertEquals(game, next(events, "game.invited").path("data").path("id").asLong());
        String path = "/api/v1/games/" + game;
        assertEquals(404, call("GET", path, token(c), null).status());
        assertEquals(409, call("POST", path + "/accept", token(a), null).status(), "can't accept one's own invitation");
        JsonNode g = call("POST", path + "/accept", token(b), null).body();
        assertEquals("active", g.path("status").asString());
        long first = g.path("first").path("id").asLong();
        String x = first == id(a) ? token(a) : token(b), o = first == id(a) ? token(b) : token(a);
        assertEquals(409, call("POST", path + "/moves", o, "{\"index\":0,\"move\":\"4\"}").status(), "not their turn");
        assertEquals(200, call("POST", path + "/moves", x, "{\"index\":0,\"move\":\"0\"}").status());
        assertEquals(200, call("POST", path + "/moves", x, "{\"index\":0,\"move\":\"0\"}").status(), "sent twice, played once");
        assertEquals(400, call("POST", path + "/moves", o, "{\"index\":1,\"move\":\"0\"}").status(), "taken");
        int i = 1;
        for (String m : new String[]{"3", "1", "4", "2"}) assertEquals(200, call("POST", path + "/moves", i % 2 == 0 ? x : o, "{\"index\":" + i++ + ",\"move\":\"" + m + "\"}").status());
        g = call("GET", path, token(a), null).body();
        assertEquals("finished", g.path("status").asString());
        assertEquals(first, g.path("winnerId").asLong());
        long chess = call("POST", "/api/v1/games", token(b), "{\"type\":\"chess\",\"opponentId\":" + id(a) + "}").body().path("id").asLong();
        assertEquals(chess, call("POST", "/api/v1/games", token(a), "{\"type\":\"chess\",\"opponentId\":" + id(b) + "}").body().path("id").asLong(), "the same game, not a second one");
        call("POST", "/api/v1/games/" + chess + "/accept", token(a), null);
        assertEquals(id(b), call("POST", "/api/v1/games/" + chess + "/resign", token(a), null).body().path("winnerId").asLong());
        assertEquals(2, call("GET", "/api/v1/games", token(a), null).body().size());
    }
}
