package dev.craftphone.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.e2ee.E2ee;
import dev.craftphone.net.ApiException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** The plugin without Minecraft, the real relay program, and phones with the mod's own encryption. */
@Timeout(180)
class BridgeTest {
    private static final String SECRET = "only-for-this-test-0123456789abcdef", PASSWORD = "a phone's password, long enough";
    @TempDir static Path relayDir;
    @TempDir Path dir;
    private static int port;
    private static Process relay;
    private static String url;

    @BeforeAll static void start() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        url = "http://localhost:" + port;
        List<String> yml = new ArrayList<>(List.of("craftphone:", "  invite-code: let-me-in", "  auth-attempts-per-minute: 1000", "  peers:"));
        for (String n : List.of("BothSMP", "OffSMP", "DownSMP", "LimitSMP", "BlockSMP", "TalkSMP", "EastSMP", "WestSMP")) yml.addAll(List.of("    - name: " + n, "      secret: " + SECRET));
        Files.write(relayDir.resolve("application.yml"), yml); // the relay reads its settings from the folder it runs in
        startRelay();
    }

    private static void startRelay() throws Exception {
        relay = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-jar", System.getProperty("relay.jar"), "--server.port=" + port)
                .directory(relayDir.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(relayDir.resolve("relay.log").toFile())).start();
        until("the relay is up", () -> {
            try { return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url + "/actuator/health")).build(), HttpResponse.BodyHandlers.discarding()).statusCode() == 200; }
            catch (Exception e) { return false; }
        });
    }

    /** Without a chance to finish, like a crash or a power cut. */
    private static void stopRelay() throws Exception { relay.destroyForcibly(); assertTrue(relay.waitFor(30, TimeUnit.SECONDS)); }

    @AfterAll static void stop() throws Exception {
        stopRelay();
        for (Path p : List.of(relayDir.resolve("relay.log"), relayDir.resolve("data/craftphone.mv.db"))) { // Windows locks the database while the relay runs
            until(p + " is free", () -> { try { Files.readAllBytes(p); return true; } catch (IOException e) { return false; } });
            String stored = Files.readString(p, StandardCharsets.ISO_8859_1);
            assertTrue(stored.contains("BothSMP"), p + " is the right file");
            for (String text : List.of("from the server", "from another server", "over there?")) assertFalse(stored.contains(text), "the relay must not see text: " + p);
        }
    }

    private static void until(String what, BooleanSupplier done) throws Exception {
        for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60); !done.getAsBoolean(); Thread.sleep(50)) if (System.nanoTime() > end) fail("Not in time: " + what);
    }

    /** What the players of one Minecraft server see. */
    private static final class Players implements Bridge.Game {
        final List<String> seen = new CopyOnWriteArrayList<>();
        final Map<UUID, String> here = new ConcurrentHashMap<>();

        @Override public CompletableFuture<Boolean> show(UUID player, Bridge.Kind kind, String contact, String text, long at) {
            if (here.containsKey(player)) seen.add(here.get(player) + " " + kind + " " + contact + ": " + text);
            return CompletableFuture.completedFuture(here.containsKey(player));
        }
        @Override public void tellAdmins(String text) { seen.add("ADMIN " + text); }

        UUID join(Bridge b, String name) { UUID id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)); here.put(id, name); b.joined(id, name); return id; }
        void quit(Bridge b, UUID id) { here.remove(id); b.left(id); }
        void sees(String line) throws Exception {
            try { until(line, () -> seen.contains(line)); } catch (AssertionError e) { fail("Expected \"" + line + "\" in " + seen); }
        }
    }

    /** A CraftPhone user: an account, and the mod's encryption. */
    private static final class Phone {
        final String name = "p" + UUID.randomUUID().toString().substring(0, 8);
        final Relay http = new Relay(new Settings(url, name, PASSWORD, 1, 1, 1, 1));
        final long id;
        final E2ee e2ee;
        long conv;

        Phone(Path dir) throws Exception {
            String body = "{\"username\":\"" + name + "\",\"password\":\"" + PASSWORD + "\",\"inviteCode\":\"let-me-in\"}";
            assertEquals(201, HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url + "/api/v1/auth/register")).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding()).statusCode());
            id = http.signIn().get("id").getAsLong();
            e2ee = new E2ee(id, dir.resolve(name), new KeyFile(dir.resolve(name + ".key")), "phone", http::call, c -> { });
            e2ee.start().get(30, TimeUnit.SECONDS);
        }

        void connect(Bridge b, String server) throws Exception {
            assertTrue(get(b.add(name)).startsWith("Asked "));
            JsonObject r = http.call("GET", "/api/v1/friends/requests", null).getAsJsonObject().getAsJsonArray("incoming").get(0).getAsJsonObject();
            assertTrue(r.getAsJsonObject("from").get("bridge").getAsBoolean(), "the phone can tell that this is a server");
            http.call("POST", "/api/v1/friends/requests/" + r.get("id").getAsLong() + "/accept", null);
            JsonObject u = new JsonObject();
            u.addProperty("userId", r.getAsJsonObject("from").get("id").getAsLong());
            conv = http.call("POST", "/api/v1/conversations/direct", u).getAsJsonObject().get("id").getAsLong();
            until(server + " knows the contact", () -> b.contactNames().contains(name));
        }

        JsonObject send(String text) throws Exception { return e2ee.send(conv, UUID.randomUUID().toString(), text, null).get(30, TimeUnit.SECONDS); }
        void reply(JsonObject to, String text) throws Exception { e2ee.send(conv, UUID.randomUUID().toString(), text, to.get("id").getAsLong()).get(30, TimeUnit.SECONDS); }

        List<JsonObject> read() throws Exception {
            JsonArray a = e2ee.reveal(http.call("GET", "/api/v1/conversations/" + conv + "/messages?limit=100", null)).get(30, TimeUnit.SECONDS).getAsJsonArray();
            List<JsonObject> out = new ArrayList<>();
            for (JsonElement e : a) if (e.getAsJsonObject().getAsJsonObject("sender").get("id").getAsLong() != id) out.add(e.getAsJsonObject());
            return out;
        }

        JsonObject gets(String text) throws Exception {
            List<JsonObject> last = List.of();
            for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60); System.nanoTime() < end; Thread.sleep(200))
                for (JsonObject m : last = read()) if (m.get("body").getAsString().startsWith(text)) return m;
            return fail("Expected \"" + text + "\" in " + last);
        }

        void confirm(JsonObject m) {
            JsonObject b = new JsonObject();
            b.addProperty("seq", m.get("seq").getAsLong());
            http.call("POST", "/api/v1/conversations/" + conv + "/delivered", b);
        }
    }

    private static String get(CompletableFuture<String> f) throws Exception { return f.get(60, TimeUnit.SECONDS); }

    private Bridge open(String server, Players players, String secret) throws Exception {
        Bridge b = new Bridge(new Settings(url, server, secret, 10, 256, 20, 72), dir.resolve(server), players, LoggerFactory.getLogger(server));
        b.start();
        return b;
    }

    private Bridge connected(String server, Players players) throws Exception {
        Bridge b = open(server, players, SECRET);
        until(server + " is connected", b::online);
        return b;
    }

    @Test void bothWaysWithReceipts() throws Exception {
        Players game = new Players();
        try (Bridge b = connected("BothSMP", game)) {
            Phone alex = new Phone(dir);
            alex.connect(b, "BothSMP");
            UUID steve = game.join(b, "Steve");
            assertEquals("To " + alex.name + ": hello from the server", get(b.send(steve, "Steve", alex.name, "hello \u00a7cfrom\nthe server")));
            JsonObject m = alex.gets("[Steve@BothSMP] hello from the server");
            assertTrue(m.get("encrypted").getAsBoolean());
            assertFalse(game.seen.toString().contains("DELIVERED"), "not before the phone says so");
            alex.confirm(m);
            game.sees("Steve DELIVERED " + alex.name + ": ");

            alex.reply(m, "hi from another server \u00a7kx");
            game.sees("Steve FROM_PHONE " + alex.name + ": hi from another server x");
            get(b.send(steve, "Steve", null, "answered with r"));
            alex.gets("[Steve@BothSMP] answered with r");
            until("the phone sees that it arrived", () -> {
                for (JsonElement c : alex.http.call("GET", "/api/v1/conversations", null).getAsJsonArray()) for (JsonElement x : c.getAsJsonObject().getAsJsonArray("members"))
                    if (x.getAsJsonObject().get("id").getAsLong() != alex.id && x.getAsJsonObject().get("deliveredSeq").getAsLong() == 2) return true;
                return false;
            });
            get(b.send(steve, "Steve", null, "and one more"));
            alex.confirm(alex.gets("[Steve@BothSMP] and one more")); // both messages at once
            until("the receipt", () -> game.seen.stream().filter(x -> x.contains("DELIVERED")).count() > 1);

            game.quit(b, steve);
            alex.send("for later");
            alex.gets("Steve is not on BothSMP right now");
            assertEquals(2, game.seen.stream().filter(s -> s.contains("DELIVERED")).count(), "one line for messages that arrive together: " + game.seen);
            game.join(b, "Steve");
            game.sees("Steve FROM_PHONE " + alex.name + ": for later");
        }
    }

    @Test void nothingIsLostWhilePhoneOrServerIsOff() throws Exception {
        Players game = new Players();
        Phone alex = new Phone(dir);
        UUID steve;
        try (Bridge b = connected("OffSMP", game)) {
            alex.connect(b, "OffSMP");
            steve = game.join(b, "Steve");
            for (int i = 0; i < 3; i++) get(b.send(steve, "Steve", alex.name, "while the phone is off " + i));
            JsonObject last = alex.gets("[Steve@OffSMP] while the phone is off 2"); // it looks only now
            assertEquals(3, alex.read().size());
            alex.confirm(last);
        }
        for (int i = 0; i < 18; i++) alex.send("while the server is off " + i);
        Players after = new Players();
        try (Bridge b = connected("OffSMP", after)) {
            after.join(b, "Steve");
            after.sees("Steve FROM_PHONE " + alex.name + ": while the server is off 17");
            assertEquals(IntStream.range(0, 18).mapToObj(i -> "Steve FROM_PHONE " + alex.name + ": while the server is off " + i).toList(), after.seen, "all, once, in order");
            get(b.send(steve, "Steve", alex.name, "keys still work"));
            alex.gets("[Steve@OffSMP] keys still work");
        }
    }

    @Test void messagesWaitForTheRelay() throws Exception {
        Players game = new Players();
        try (Bridge b = connected("DownSMP", game)) {
            Phone alex = new Phone(dir);
            alex.connect(b, "DownSMP");
            UUID steve = game.join(b, "Steve");
            get(b.send(steve, "Steve", alex.name, "first"));
            alex.gets("[Steve@DownSMP] first");
            stopRelay();
            until("the plugin noticed", () -> !b.online());
            assertTrue(get(b.send(steve, "Steve", alex.name, "sent into the void")).startsWith("Saved, the relay can't be reached"));
            assertTrue(get(b.status(steve)).contains("1 waiting"));
            startRelay();
            until("connected again", b::online);
            alex.gets("[Steve@DownSMP] sent into the void");
            alex.reply(alex.read().get(0), "still there");
            game.sees("Steve FROM_PHONE " + alex.name + ": still there");
            assertEquals(2, alex.read().size(), "sent once");
        }
    }

    @Test void limitsAndSizes() throws Exception {
        Players game = new Players();
        try (Bridge b = connected("LimitSMP", game)) {
            Phone alex = new Phone(dir);
            alex.connect(b, "LimitSMP");
            UUID steve = game.join(b, "Steve");
            assertTrue(get(b.send(steve, "Steve", alex.name, "x".repeat(257))).startsWith("That is too long"));
            assertTrue(get(b.send(steve, "Steve", alex.name, " \u200b ")).startsWith("There is no text"));
            assertTrue(get(b.send(steve, "Steve", "nobody_here", "x")).startsWith("This server has no contact"));
            for (int i = 0; i < 10; i++) assertTrue(get(b.send(steve, "Steve", alex.name, "n" + i)).startsWith("To "));
            assertTrue(get(b.send(steve, "Steve", alex.name, "one too many")).contains("too many"));
            alex.gets("[Steve@LimitSMP] n9");
            for (int i = 0; i < 24; i++) alex.send("spam " + i);
            alex.gets("Too many messages at once");
            until("20 of them", () -> game.seen.size() >= 20);
            Thread.sleep(1500); // the rest must not come
            assertEquals(20, game.seen.stream().filter(s -> s.contains("spam")).count());
            assertEquals(1, alex.read().stream().filter(m -> m.get("body").getAsString().startsWith("Too many")).count(), "told once");
        }
    }

    @Test void blockedAndUnknown() throws Exception {
        Players game = new Players();
        try (Bridge b = connected("BlockSMP", game)) {
            Phone alex = new Phone(dir);
            alex.connect(b, "BlockSMP");
            UUID steve = game.join(b, "Steve");
            get(b.block(steve, alex.name, true));
            alex.send("@Steve let me in");
            alex.gets("It could not be delivered to Steve");
            get(b.block(steve, alex.name, false));
            alex.send("@Nobody hi");
            alex.gets("There is no player Nobody on BlockSMP");
            assertEquals(1, game.seen.size(), "only the admins' news: " + game.seen);

            get(b.send(steve, "Steve", alex.name, "before the block"));
            JsonObject m = alex.gets("[Steve@BlockSMP] before the block");
            alex.http.call("POST", "/api/v1/blocks/" + m.getAsJsonObject("sender").get("id").getAsLong(), null);
            until("the contact is gone", () -> !b.contactNames().contains(alex.name));
            assertTrue(get(b.send(steve, "Steve", alex.name, "after the block")).startsWith("This server has no contact"));
            assertEquals(2, alex.read().stream().filter(x -> !x.get("body").getAsString().startsWith("[")).count());
        }
        assertTrue(new Phone(dir).http.call("GET", "/api/v1/friends", null).getAsJsonArray().isEmpty(), "nobody becomes a contact without agreeing");
        Players none = new Players();
        try (Bridge wrong = open("LimitSMP", none, "a-wrong-secret-0123456789abcdef")) {
            UUID eve = none.join(wrong, "Eve");
            until("refused", () -> { try { return get(wrong.status(eve)).contains("Wrong username or password"); } catch (Exception e) { return false; } });
            assertFalse(wrong.online());
        }
    }

    @Test void anAnswerNeverReachesTheWrongPlayer() throws Exception {
        Players game = new Players();
        try (Bridge b = connected("TalkSMP", game)) {
            Phone alex = new Phone(dir);
            alex.connect(b, "TalkSMP");
            UUID steve = game.join(b, "Steve"), bob = game.join(b, "Bob");
            get(b.send(steve, "Steve", alex.name, "I am Steve"));
            JsonObject fromSteve = alex.gets("[Steve@TalkSMP] I am Steve");
            alex.send("only Steve wrote");
            game.sees("Steve FROM_PHONE " + alex.name + ": only Steve wrote");
            get(b.send(bob, "Bob", alex.name, "I am Bob"));
            alex.gets("[Bob@TalkSMP] I am Bob");
            alex.send("a secret for one of them");
            alex.gets("Who is this for?");
            alex.reply(fromSteve, "a reply");
            game.sees("Steve FROM_PHONE " + alex.name + ": a reply");
            alex.send("@bob a name");
            game.sees("Bob FROM_PHONE " + alex.name + ": a name");
            alex.send("goes on with Bob");
            game.sees("Bob FROM_PHONE " + alex.name + ": goes on with Bob");
            assertFalse(game.seen.toString().contains("secret"));
        }
    }

    @Test void twoMinecraftServersWithThePlugin() throws Exception {
        Players east = new Players(), west = new Players();
        try (Bridge e = connected("EastSMP", east); Bridge w = connected("WestSMP", west)) {
            assertTrue(get(e.add("WestSMP")).startsWith("Asked "));
            west.sees("ADMIN EastSMP asks to connect their phone with this server. To allow it: /phone add EastSMP");
            assertEquals("EastSMP is now a contact", get(w.add("EastSMP")));
            until("both know", () -> e.contactNames().contains("WestSMP"));
            UUID ann = east.join(e, "Ann"), will = west.join(w, "Will");
            get(e.send(ann, "Ann", "Will@WestSMP", "over there?"));
            west.sees("Will FROM_PHONE Ann@EastSMP: over there?");
            get(w.send(will, "Will", null, "here"));
            east.sees("Ann FROM_PHONE Will@WestSMP: here");
            get(e.send(ann, "Ann", "WestSMP", "for nobody")); // refused there, without an endless exchange of notes
            Thread.sleep(2000);
            assertEquals(1, west.seen.stream().filter(s -> s.startsWith("Will ") && s.contains("FROM_PHONE")).count());
        }
    }

    @Test void settingsAreChecked() {
        for (String[] s : new String[][]{{"https://relay.example.com", "OneSMP", SECRET}, {"http://relay.test", "OneSMP", SECRET}, {"https://relay.test", "not a name", SECRET}, {"https://relay.test", "OneSMP", "CHANGE_ME"}, {null, "OneSMP", SECRET}, {"::", "OneSMP", SECRET}})
            assertFalse(assertThrows(IllegalArgumentException.class, () -> new Settings(s[0], s[1], s[2], 1, 1, 1, 1)).getMessage().contains(SECRET));
        assertFalse(new Settings("https://relay.test/", "OneSMP", SECRET, 1, 1, 1, 1).toString().contains(SECRET));
        assertThrows(ApiException.class, () -> new Relay(new Settings("http://localhost:1", "OneSMP", SECRET, 1, 1, 1, 1)).signIn());
    }
}
