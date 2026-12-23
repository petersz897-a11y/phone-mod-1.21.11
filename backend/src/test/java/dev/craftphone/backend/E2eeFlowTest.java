package dev.craftphone.backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/** The server's part of end-to-end encryption. It never looks inside the packages, so random bytes stand in for them here. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class E2eeFlowTest {
    @LocalServerPort int port;
    @Autowired JdbcClient db;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    record Res(int status, JsonNode body) { String code() { return body.path("error").path("code").asString(); } }
    record User(long id, String name, String token, String device) {}

    Res call(String method, String path, String token, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()));
    }

    static String blob(String s) { return Base64.getEncoder().encodeToString(s.getBytes()); }
    static String device(String id, int packages) {
        List<String> kp = new ArrayList<>();
        for (int i = 0; i < packages; i++) kp.add("\"" + blob(id + " one-time " + i) + "\"");
        return "{\"deviceId\":\"" + id + "\",\"signatureKey\":\"" + blob(id + " key") + "\",\"lastResort\":\"" + blob(id + " last") + "\",\"keyPackages\":" + kp + "}";
    }

    User user(String base, int packages) throws Exception {
        String name = base + UUID.randomUUID().toString().substring(0, 6);
        JsonNode r = call("POST", "/auth/register", null, "{\"username\":\"" + name + "\",\"password\":\"correct horse battery\"}").body();
        User u = new User(r.path("user").path("id").asLong(), name, r.path("accessToken").asString(), UUID.randomUUID().toString());
        assertEquals(200, call("PUT", "/e2ee/device", u.token(), device(u.device(), packages)).status());
        return u;
    }

    void befriend(User a, User b) throws Exception {
        long id = call("POST", "/friends/requests", a.token(), "{\"userId\":" + b.id() + "}").body().path("id").asLong();
        assertEquals(200, call("POST", "/friends/requests/" + id + "/accept", b.token(), null).status());
    }

    long group(User owner, User... others) throws Exception {
        List<Long> ids = new ArrayList<>();
        for (User o : others) { befriend(owner, o); ids.add(o.id()); }
        return call("POST", "/conversations/group", owner.token(), "{\"name\":\"Crew\",\"memberIds\":" + ids + "}").body().path("id").asLong();
    }

    static String commit(long generation, long epoch, boolean first, String tag, User... roster) {
        List<String> ids = new ArrayList<>();
        for (User u : roster) ids.add("\"" + u.device() + "\"");
        return "{\"generation\":" + generation + ",\"epoch\":" + epoch + (first ? "" : ",\"commit\":\"" + blob(tag) + "\"") + ",\"welcome\":\"" + blob("welcome " + tag) + "\",\"devices\":" + ids + "}";
    }

    static String message(long generation, long epoch, String clientId, String cipher) {
        return "{\"clientId\":\"" + clientId + "\",\"e2ee\":{\"generation\":" + generation + ",\"epoch\":" + epoch + ",\"data\":\"" + blob(cipher) + "\"}}";
    }

    @Test void ciphertextIsStoredInOrderAndPlaintextIsRefused() throws Exception {
        User a = user("ann", 1), b = user("ben", 1), eve = user("eve", 1);
        befriend(a, b);
        long conv = call("POST", "/conversations/direct", a.token(), "{\"userId\":" + b.id() + "}").body().path("id").asLong();
        String msgs = "/conversations/" + conv + "/messages", e2ee = "/e2ee/conversations/" + conv;
        // An old, unencrypted message stays readable and is marked as such.
        JsonNode old = call("POST", msgs, a.token(), "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"from before\"}").body();
        assertFalse(old.path("encrypted").asBoolean());

        assertEquals("stale_epoch", call("POST", msgs, a.token(), message(1, 1, "c0", "x")).code(), "no group yet");
        Res made = call("POST", e2ee + "/commits", a.token(), commit(0, 0, true, "g1", a, b));
        assertEquals(200, made.status(), String.valueOf(made.body()));
        assertEquals(1, made.body().path("generation").asLong());
        assertEquals(1, made.body().path("epoch").asLong());

        Res plain = call("POST", msgs, a.token(), "{\"clientId\":\"p1\",\"body\":\"sneaky plaintext\"}");
        assertEquals(409, plain.status());
        assertEquals("encryption_required", plain.code());
        assertEquals("encryption_required", call("PATCH", "/messages/" + old.path("id").asLong(), a.token(), "{\"body\":\"sneaky edit\"}").code());

        String cid = UUID.randomUUID().toString();
        JsonNode sent = call("POST", msgs, a.token(), message(1, 1, cid, "cipher-1")).body();
        assertTrue(sent.path("encrypted").asBoolean());
        assertEquals("", sent.path("body").asString());
        assertEquals(sent.path("id"), call("POST", msgs, a.token(), message(1, 1, cid, "cipher-1")).body().path("id"), "a retry is stored once");
        assertEquals("stale_epoch", call("POST", msgs, b.token(), message(1, 2, "c2", "x")).code());
        long id = sent.path("id").asLong();
        assertEquals(200, call("PATCH", "/messages/" + id, a.token(), message(1, 1, "e1", "cipher-edit")).status());

        JsonNode log = call("GET", e2ee + "?after=0", b.token(), null).body();
        assertEquals(List.of("welcome", "message", "edit"), kinds(log));
        assertEquals(blob("cipher-1"), log.path("entries").get(1).path("data").asString());
        assertEquals(id, log.path("entries").get(2).path("messageId").asLong());
        assertEquals(a.id(), log.path("entries").get(1).path("senderId").asLong());
        assertEquals(log.path("entries").get(0).path("id").asLong(), log.path("since").asLong());
        assertEquals(2, log.path("devices").size());

        for (String[] r : new String[][]{{"GET", e2ee + "?after=0", null}, {"POST", e2ee + "/commits", commit(1, 1, false, "evil", eve)}, {"POST", e2ee + "/key-packages", "{\"devices\":[\"" + a.device() + "\"]}"},
                {"POST", msgs, message(1, 1, "z", "z")}})
            assertEquals(404, call(r[0], r[1], eve.token(), r[2]).status(), r[1] + " is for members only");

        // Deleting removes the ciphertext too; nothing readable was ever stored.
        assertEquals(200, call("DELETE", "/messages/" + id, a.token(), null).status());
        JsonNode after = call("GET", e2ee + "?after=0", b.token(), null).body();
        assertEquals(List.of("welcome", "erased", "erased"), kinds(after));
        assertTrue(after.path("entries").get(1).path("data").isNull());
        JsonNode last = after.path("entries").get(2);
        assertEquals(last.path("at"), call("GET", e2ee + "?after=" + last.path("id").asLong(), b.token(), null).body().path("afterAt"), "a device can check its place in the log");
        assertTrue(call("GET", e2ee + "?after=999999", b.token(), null).body().path("afterAt").isNull());
        assertEquals(0, db.sql("SELECT COUNT(*) FROM messages WHERE body LIKE '%sneaky%' OR (encrypted = TRUE AND body <> '')").query(Long.class).single());
    }

    static List<String> kinds(JsonNode log) { List<String> k = new ArrayList<>(); log.path("entries").forEach(e -> k.add(e.path("kind").asString())); return k; }

    @Test void onlyOneOfTwoCommitsForAnEpochWins() throws Exception {
        User a = user("ann", 0), b = user("ben", 0), c = user("cat", 0);
        long conv = group(a, b, c);
        String path = "/e2ee/conversations/" + conv + "/commits";
        List<Res> first = atOnce(() -> call("POST", path, a.token(), commit(0, 0, true, "a", a, b, c)), () -> call("POST", path, b.token(), commit(0, 0, true, "b", a, b, c)));
        assertEquals(1, first.stream().filter(r -> r.status() == 200).count(), first.toString());
        for (int epoch = 1; epoch <= 10; epoch++) {
            int e = epoch;
            List<Res> r = atOnce(() -> call("POST", path, a.token(), commit(1, e, false, "a" + e, a, b, c)), () -> call("POST", path, b.token(), commit(1, e, false, "b" + e, a, b, c)),
                    () -> call("POST", path, c.token(), commit(1, e, false, "c" + e, a, b, c)));
            assertEquals(1, r.stream().filter(x -> x.status() == 200).count(), r.toString());
            assertEquals(2, r.stream().filter(x -> x.status() == 409 && x.code().equals("stale_epoch")).count(), r.toString());
        }
        JsonNode log = call("GET", "/e2ee/conversations/" + conv + "?after=0", a.token(), null).body();
        List<Long> epochs = new ArrayList<>();
        log.path("entries").forEach(x -> epochs.add(x.path("epoch").asLong()));
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L), epochs, "one commit per epoch, in order");
    }

    @Test void aKeyPackageIsHandedOutOnlyOnceAndThenTheLastResort() throws Exception {
        User a = user("ann", 0), b = user("ben", 8);
        long conv = group(a, b);
        String body = "{\"devices\":[\"" + b.device() + "\"]}";
        List<Callable<Res>> claims = new ArrayList<>();
        for (int i = 0; i < 12; i++) claims.add(() -> call("POST", "/e2ee/conversations/" + conv + "/key-packages", a.token(), body));
        Set<String> oneTime = new HashSet<>();
        int last = 0;
        for (Res r : atOnce(claims)) {
            String kp = r.body().get(0).path("keyPackage").asString();
            if (kp.equals(blob(b.device() + " last"))) last++;
            else assertTrue(oneTime.add(kp), "handed out twice");
        }
        assertEquals(8, oneTime.size());
        assertEquals(4, last);
        assertEquals(0, call("PUT", "/e2ee/device", b.token(), device(b.device(), 0)).body().path("keyPackages").asInt(), "the owner can see that new ones are needed");
    }

    @Test void nothingIsAcceptedWhileSomeoneWhoLeftIsStillInTheGroup() throws Exception {
        User a = user("ann", 0), b = user("ben", 0), c = user("cat", 0);
        long conv = group(a, b, c);
        String e2ee = "/e2ee/conversations/" + conv, msgs = "/conversations/" + conv + "/messages";
        assertEquals(200, call("POST", e2ee + "/commits", a.token(), commit(0, 0, true, "g", a, b, c)).status());
        assertEquals(204, call("DELETE", "/conversations/" + conv + "/members/" + c.id(), a.token(), null).status());
        assertEquals("members_changed", call("POST", msgs, a.token(), message(1, 1, "m1", "x")).code());
        assertEquals("members_changed", call("POST", e2ee + "/commits", a.token(), commit(1, 1, false, "keeps", a, b, c)).code(), "a commit cannot keep them either");
        assertEquals(200, call("POST", e2ee + "/commits", a.token(), commit(1, 1, false, "out", a, b)).status());
        assertEquals(200, call("POST", msgs, a.token(), message(1, 2, "m1", "x")).status());
        // Signing out drops the device in the same way.
        assertEquals(204, call("POST", "/auth/logout", b.token(), null).status());
        assertEquals("members_changed", call("POST", msgs, a.token(), message(1, 2, "m2", "x")).code());
        assertEquals(1, call("GET", e2ee + "?after=0", a.token(), null).body().path("devices").size());
    }

    @Test void bigLogsArriveInSmallPagesAndHandshakesStayInProportionToTheGroup() throws Exception {
        User a = user("ann", 0), b = user("ben", 0);
        long conv = group(a, b);
        String e2ee = "/e2ee/conversations/" + conv, big = "x".repeat(8_000);
        assertEquals(200, call("POST", e2ee + "/commits", a.token(), commit(0, 0, true, "g", a, b)).status());
        assertEquals(400, call("POST", e2ee + "/commits", a.token(), commit(1, 1, false, "x".repeat(60_000), a, b)).status(), "nobody needs this much for two devices");
        for (int e = 1; e <= 40; e++) assertEquals(200, call("POST", e2ee + "/commits", a.token(), commit(1, e, false, big, a, b)).status());
        long after = 0;
        int seen = 0, pages = 0;
        while (true) {
            JsonNode page = call("GET", e2ee + "?after=" + after, b.token(), null).body();
            assertTrue(page.toString().length() < 600_000, page.toString().length() + " characters in one answer");
            pages++;
            seen += page.path("entries").size();
            if (!page.path("more").asBoolean()) break;
            after = page.path("entries").get(page.path("entries").size() - 1).path("id").asLong();
        }
        assertEquals(41, seen);
        assertTrue(pages > 1);
    }

    @Test void signingADeviceOutTellsTheOthersAtOnce() throws Exception {
        User a = user("ann", 0), b = user("ben", 0);
        long conv = group(a, b);
        assertEquals(200, call("POST", "/e2ee/conversations/" + conv + "/commits", a.token(), commit(0, 0, true, "g", a, b)).status());
        var events = new java.util.concurrent.LinkedBlockingQueue<String>();
        var ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/ws"), new java.net.http.WebSocket.Listener() {
            @Override public java.util.concurrent.CompletionStage<?> onText(java.net.http.WebSocket w, CharSequence d, boolean last) { events.add(d.toString()); w.request(1); return null; }
        }).get();
        ws.sendText("{\"type\":\"auth\",\"token\":\"" + a.token() + "\"}", true).get();
        assertTrue(String.valueOf(events.poll(5, java.util.concurrent.TimeUnit.SECONDS)).contains("ready"));
        assertEquals(204, call("POST", "/auth/logout", b.token(), null).status());
        String e;
        do { e = events.poll(5, java.util.concurrent.TimeUnit.SECONDS); } while (e != null && !e.contains("e2ee.changed"));
        assertNotNull(e, "the group learns that a device is out");
        assertTrue(e.contains("\"conversationId\":" + conv), e);
        ws.abort();
    }

    @Test void devicesAreTiedToTheirAccountAndSession() throws Exception {
        User a = user("ann", 0), b = user("ben", 0);
        assertEquals("device_taken", call("PUT", "/e2ee/device", b.token(), device(a.device(), 0)).code());
        String other = device(a.device(), 0).replace(blob(a.device() + " key"), blob("swapped key"));
        assertEquals("device_taken", call("PUT", "/e2ee/device", a.token(), other).code(), "a device never changes its key");
        String again = call("POST", "/auth/login", null, "{\"username\":\"" + a.name() + "\",\"password\":\"correct horse battery\"}").body().path("accessToken").asString();
        assertEquals(200, call("PUT", "/e2ee/device", again, device(a.device(), 0)).status(), "the same install may sign in again");
        assertEquals(400, call("PUT", "/e2ee/device", a.token(), device("not valid!", 0)).status());
        assertEquals(400, call("PUT", "/e2ee/device", a.token(), device(UUID.randomUUID().toString(), 0).replace(blob("x"), "").replace("\"lastResort\":\"", "\"lastResort\":\"%%%")).status());
    }

    @SafeVarargs
    final List<Res> atOnce(Callable<Res>... calls) throws Exception { return atOnce(List.of(calls)); }

    List<Res> atOnce(List<Callable<Res>> calls) throws Exception {
        try (var pool = Executors.newFixedThreadPool(calls.size())) {
            List<Res> out = new ArrayList<>();
            for (var f : pool.invokeAll(calls)) out.add(f.get());
            return out;
        }
    }
}
