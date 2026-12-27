package dev.craftphone.backend;

import dev.craftphone.backend.common.Props;
import dev.craftphone.backend.maintenance.CleanupJob;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The relay's side of connected Minecraft servers: accounts from the config file, the invite code, receipts, the delivery log and the trimmed key log. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:peers;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "craftphone.invite-code=let-me-in", "craftphone.auth-attempts-per-minute=20", "craftphone.peers[0].name=TestSMP", "craftphone.peers[0].secret=" + PeerFlowTest.SECRET})
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class PeerFlowTest {
    static final String SECRET = "only-for-this-test-0123456789abcdef";
    private static final long NEVER = Long.MAX_VALUE / 2;
    @LocalServerPort int port;
    @Autowired JdbcClient db;
    @Autowired CleanupJob cleanup;
    @Autowired Props props;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    record Res(int status, JsonNode body) { String code() { return body.path("error").path("code").asString(); } }

    private Res call(String method, String path, String token, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        HttpResponse<String> r = http.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()));
    }

    private static String login(String name, String secret) { return "{\"username\":\"" + name + "\",\"password\":\"" + secret + "\"}"; }

    private JsonNode phone(String base) throws Exception {
        Res r = call("POST", "/auth/register", null, "{\"username\":\"" + base + UUID.randomUUID().toString().substring(0, 6) + "\",\"password\":\"correct horse battery\",\"inviteCode\":\"let-me-in\"}");
        assertEquals(201, r.status(), String.valueOf(r.body()));
        return r.body();
    }

    private static String token(JsonNode account) { return account.path("accessToken").asString(); }
    private static long id(JsonNode account) { return account.path("user").path("id").asLong(); }

    /** The server asks, the phone agrees; only then is there a chat. */
    private long connect(JsonNode smp, JsonNode phone) throws Exception {
        assertEquals("not_friends", call("POST", "/conversations/direct", token(smp), "{\"userId\":" + id(phone) + "}").code());
        long request = call("POST", "/friends/requests", token(smp), "{\"userId\":" + id(phone) + "}").body().path("id").asLong();
        assertEquals(200, call("POST", "/friends/requests/" + request + "/accept", token(phone), null).status());
        return call("POST", "/conversations/direct", token(smp), "{\"userId\":" + id(phone) + "}").body().path("id").asLong();
    }

    private Res send(long conv, JsonNode from, String text) throws Exception {
        return call("POST", "/conversations/" + conv + "/messages", token(from), "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"" + text + "\"}");
    }

    @Test void onlyTheSecretAndTheInviteCodeOpenTheRelay() throws Exception {
        assertEquals("invite_required", call("POST", "/auth/register", null, "{\"username\":\"stranger\",\"password\":\"correct horse battery\"}").code());
        assertEquals("invite_required", call("POST", "/auth/register", null, "{\"username\":\"stranger\",\"password\":\"correct horse battery\",\"inviteCode\":\"guess\"}").code());
        assertEquals(401, call("POST", "/auth/login", null, login("TestSMP", "wrong-wrong-wrong")).status());
        Res smp = call("POST", "/auth/login", null, login("TestSMP", SECRET));
        assertEquals(200, smp.status());
        assertTrue(smp.body().path("user").path("bridge").asBoolean());
        assertFalse(phone("pat").path("user").has("bridge"));
        assertEquals("username_taken", call("POST", "/auth/register", null, "{\"username\":\"testsmp\",\"password\":\"correct horse battery\",\"inviteCode\":\"let-me-in\"}").code());
    }

    @Test void strangersCannotLockAServerOut(CapturedOutput log) throws Exception {
        for (int i = 0; i <= props.authAttemptsPerMinute(); i++) { // each from another address, as many as a name may have
            HttpRequest wrong = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login")).header("Content-Type", "application/json")
                    .header("X-Forwarded-For", "203.0.113." + i % 250).POST(HttpRequest.BodyPublishers.ofString(login("TestSMP", "wrong"))).build();
            assertEquals(401, http.send(wrong, HttpResponse.BodyHandlers.ofString()).statusCode());
        }
        assertEquals(200, call("POST", "/auth/login", null, login("TestSMP", SECRET)).status());
        assertTrue(log.getOut().contains("Refused a sign-in as the server TestSMP with a wrong secret, from 203.0.113.1"));
        assertFalse(log.getOut().contains(SECRET));
    }

    @Test void receiptsAndTheDeliveryLog(CapturedOutput log) throws Exception {
        JsonNode smp = call("POST", "/auth/login", null, login("TestSMP", SECRET)).body(), alex = phone("alex");
        long conv = connect(smp, alex);
        assertEquals(200, send(conv, smp, "a very private text").status());
        assertEquals(0, delivered(conv, smp, alex));
        assertEquals(204, call("POST", "/conversations/" + conv + "/delivered", token(alex), "{\"seq\":" + NEVER + "}").status());
        assertEquals(1, delivered(conv, smp, alex), "never more than was sent");
        send(conv, smp, "second");
        assertEquals(204, call("POST", "/conversations/" + conv + "/read", token(alex), "{\"seq\":2}").status());
        assertEquals(2, delivered(conv, smp, alex), "what was read has arrived");
        assertEquals(404, call("POST", "/conversations/" + conv + "/delivered", token(phone("eve")), "{\"seq\":1}").status());

        call("POST", "/blocks/" + id(smp), token(alex), null);
        assertEquals("not_friends", send(conv, smp, "third").code());
        for (String line : List.of("stored chat=" + conv, "delivered chat=" + conv, "refused chat=" + conv + " from=TestSMP reason=not_friends")) assertTrue(log.getOut().contains(line), line);
        assertFalse(log.getOut().contains("private text"));
    }

    private long delivered(long conv, JsonNode viewer, JsonNode who) throws Exception {
        for (JsonNode c : call("GET", "/conversations", token(viewer), null).body()) if (c.path("id").asLong() == conv)
            for (JsonNode m : c.path("members")) if (m.path("id").asLong() == id(who)) return m.path("deliveredSeq").asLong(-1);
        return fail("not in the list");
    }

    @Test void phoneChatsHaveReceiptsUnlessTheReaderIsHidden() throws Exception {
        JsonNode a = phone("ann"), b = phone("ben");
        long conv = connect(a, b);
        send(conv, a, "hi");
        assertEquals(204, call("POST", "/conversations/" + conv + "/delivered", token(b), "{\"seq\":1}").status());
        assertEquals(1, delivered(conv, a, b));
        db.sql("UPDATE users SET show_status = 'nobody' WHERE id = ?").param(id(b)).update();
        assertEquals(-1, delivered(conv, a, b), "it would show when someone hidden is there");
    }

    @Test void serversTakeNoCallsAndJoinNoGroups() throws Exception {
        JsonNode smp = call("POST", "/auth/login", null, login("TestSMP", SECRET)).body(), kim = phone("kim"), lee = phone("lee");
        long conv = connect(smp, kim);
        connect(kim, lee);
        assertEquals("server_account", call("POST", "/calls", token(kim), "{\"conversationId\":" + conv + "}").code());
        assertEquals("server_account", call("POST", "/conversations/group", token(kim), "{\"name\":\"x\",\"memberIds\":[" + id(smp) + "]}").code());
        assertEquals("server_account", call("POST", "/gifts/send", token(kim), "{\"toUserId\":" + id(smp) + ",\"giftId\":\"rose\",\"idempotencyKey\":\"k1\"}").code());
        long group = call("POST", "/conversations/group", token(kim), "{\"name\":\"x\",\"memberIds\":[" + id(lee) + "]}").body().path("id").asLong();
        assertEquals("server_account", call("POST", "/conversations/" + group + "/members", token(kim), "{\"userId\":" + id(smp) + "}").code());
    }

    @Test void keyChangesAreTrimmedOnlyWhenEveryDeviceHasThem() throws Exception {
        JsonNode a = phone("amy"), b = phone("bob");
        long conv = connect(a, b);
        String da = UUID.randomUUID().toString(), dev = UUID.randomUUID().toString(), e2ee = "/e2ee/conversations/" + conv;
        assertEquals(200, call("PUT", "/e2ee/device", token(a), E2eeFlowTest.device(da, 1)).status());
        assertEquals(200, call("PUT", "/e2ee/device", token(b), E2eeFlowTest.device(dev, 1)).status());
        String roster = "\"devices\":[\"" + da + "\",\"" + dev + "\"]}";
        assertEquals(200, call("POST", e2ee + "/commits", token(a), "{\"generation\":0,\"epoch\":0,\"welcome\":\"" + E2eeFlowTest.blob("w") + "\"," + roster).status());
        long last = call("POST", e2ee + "/commits", token(a), "{\"generation\":1,\"epoch\":1,\"commit\":\"" + E2eeFlowTest.blob("c") + "\"," + roster).body().path("id").asLong();
        long later = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(100);

        call("GET", e2ee + "?after=" + last, token(a), null);
        assertEquals(0, cleanup.run(later).keyChanges(), "the other phone has not read them");
        call("GET", e2ee + "?after=" + last, token(b), null);
        assertEquals(0, cleanup.run(System.currentTimeMillis()).keyChanges(), "a phone that was signed out may still come back for them");
        long rows = db.sql("SELECT COUNT(*) FROM e2ee_log").query(Long.class).single();
        assertEquals(2, cleanup.run(later).keyChanges());
        assertEquals(0, cleanup.run(later).keyChanges());
        assertEquals(rows, db.sql("SELECT COUNT(*) FROM e2ee_log").query(Long.class).single(), "phones check their place by the rows, so those stay");
        assertFalse(call("GET", e2ee + "?after=" + last, token(b), null).body().path("afterAt").isNull());
    }

    // ---- the config file ----

    private static ConfigurableApplicationContext start(String database, String... settings) {
        List<String> args = new ArrayList<>(List.of(settings));
        args.add("--spring.datasource.url=jdbc:h2:mem:" + database + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1");
        args.add("--server.port=0");
        return new SpringApplicationBuilder(CraftPhoneBackend.class).run(args.toArray(String[]::new));
    }

    @Test void changingOrRemovingAPeerSignsItOut() {
        String name = "--craftphone.peers[0].name=OneSMP", secret = "--craftphone.peers[0].secret=";
        try (var app = start("peerchange", name, secret + SECRET)) {
            app.getBean(JdbcClient.class).sql("INSERT INTO sessions (user_id, access_hash, access_expires, refresh_hash, refresh_expires, created_at, last_used) SELECT id, 'a', 1, 'r', ?, 1, 1 FROM users")
                    .param(NEVER).update();
        }
        try (var app = start("peerchange", name, secret + SECRET)) { assertFalse(revoked(app), "nothing changed"); }
        try (var app = start("peerchange", name, secret + "another-secret-0123456789abcdef")) { assertTrue(revoked(app), "new secret"); }
        try (var app = start("peerchange")) {
            assertEquals("removed", app.getBean(JdbcClient.class).sql("SELECT password_hash FROM users").query(String.class).single());
        }
    }

    private static boolean revoked(ConfigurableApplicationContext app) {
        return app.getBean(JdbcClient.class).sql("SELECT revoked FROM sessions").query(Boolean.class).single();
    }

    @Test void refusesPlaceholdersAndPlayersNames() {
        assertStartFails("peerbad1", "CHANGE_ME", "OneSMP");
        assertStartFails("peerbad2", SECRET, "not a name");
        try (var app = start("peerbad3")) {
            app.getBean(JdbcClient.class).sql("INSERT INTO users (username, username_lower, display_name, password_hash, created_at) VALUES ('OneSMP', 'onesmp', 'A player', 'x', 1)").update();
        }
        assertStartFails("peerbad3", SECRET, "OneSMP");
        assertThrows(Exception.class, () -> start("peerbad4", "--craftphone.invite-code=CHANGE_ME").close());
    }

    private static void assertStartFails(String database, String secret, String name) {
        Throwable t = assertThrows(Exception.class, () -> start(database, "--craftphone.peers[0].name=" + name, "--craftphone.peers[0].secret=" + secret).close());
        StringBuilder all = new StringBuilder();
        for (; t != null; t = t.getCause()) all.append(t.getMessage());
        assertTrue(all.toString().contains("craftphone.peers"), all.toString());
        assertFalse(all.toString().contains(secret), "the secret is not printed");
    }
}
