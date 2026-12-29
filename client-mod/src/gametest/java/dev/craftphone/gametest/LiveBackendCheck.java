package dev.craftphone.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.e2ee.E2ee;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.Notification;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The Minecraft client (signed in through the phone) against a real running backend, with a second user acting
 * over plain HTTP from this test: friend request and message arrive live, and a reply typed into the phone reaches them.
 */
final class LiveBackendCheck {
    private final ClientGameTestContext ctx;
    private final String base;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private final HttpClient http = HttpClient.newHttpClient();

    LiveBackendCheck(ClientGameTestContext ctx, String base, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.base = base; this.check = check; this.log = log;
    }

    private JsonElement call(String method, String path, String token, String body) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
            if (token != null) b.header("Authorization", "Bearer " + token);
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            String r = http.send(b.build(), HttpResponse.BodyHandlers.ofString()).body();
            return r.isBlank() ? new JsonObject() : JsonParser.parseString(r);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private boolean waitFor(BooleanSupplier onClient, int maxTicks) {
        for (int i = 0; i < maxTicks; i++) {
            if (ctx.computeOnClient(c -> onClient.getAsBoolean())) return true;
            ctx.waitTick();
        }
        return false;
    }

    private boolean hasNotification(String app, String text) {
        for (Notification n : PhoneOS.get().notifications().all())
            if (n.appId().equals(app) && (n.title() + " " + n.body()).contains(text)) return true;
        return false;
    }

    private static String read(java.nio.file.Path p) {
        try { return java.nio.file.Files.readString(p); } catch (Exception e) { return ""; }
    }

    void run() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String me = "mc_" + suffix, friend = "friend_" + suffix;
        ctx.runOnClient(c -> {
            if (PhoneOS.get().backend().signedIn()) PhoneOS.get().backend().logout();
            PhoneOS.get().settings().backendUrl = base;
            PhoneOS.get().backend().register(me, "Minecraft Player", "phone-test-password", "");
        });
        check.accept(waitFor(() -> PhoneOS.get().backend().state() == BackendClient.State.ONLINE, 200), "phone registered and live connection is up");
        long myId = ctx.computeOnClient(c -> PhoneOS.get().backend().myId());
        ctx.waitTicks(10); // account.json is written in the background
        String accountJson = read(ctx.computeOnClient(c -> PhoneOS.get().dir().resolve("data/account.json")));
        check.accept(accountJson.contains("\"user\"") && !accountJson.contains("\"refreshToken\": \""), "account.json holds the profile but no refresh token");
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().backend().sessionSaved()), "refresh token saved in the OS credential store (read back verified)");
        check.accept(ctx.computeOnClient(c -> new BackendClient(PhoneOS.get()).signedIn()), "a fresh client (as after a restart) resumes the session from the credential store");

        JsonObject f = call("POST", "/api/v1/auth/register", null,
                "{\"username\":\"" + friend + "\",\"displayName\":\"Steve\",\"password\":\"friend-password-1\"}").getAsJsonObject();
        String ft = f.get("accessToken").getAsString();
        call("POST", "/api/v1/friends/requests", ft, "{\"userId\":" + myId + "}");
        check.accept(waitFor(() -> hasNotification("friends", "Steve"), 100), "friend request arrived live as a phone notification");

        ctx.runOnClient(c -> PhoneOS.get().backend().get("/api/v1/friends/requests").thenAccept(r -> {
            long id = r.getAsJsonObject().getAsJsonArray("incoming").get(0).getAsJsonObject().get("id").getAsLong();
            PhoneOS.get().backend().post("/api/v1/friends/requests/" + id + "/accept", null);
        }));
        ctx.waitTicks(20);
        check.accept(call("GET", "/api/v1/friends", ft, null).getAsJsonArray().size() == 1, "phone accepted; friendship visible to the other user");

        long conv = call("POST", "/api/v1/conversations/direct", ft, "{\"userId\":" + myId + "}").getAsJsonObject().get("id").getAsLong();
        String messages = "/api/v1/conversations/" + conv + "/messages";
        call("POST", messages, ft, "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"" + LeakCheck.OLD_PLAIN_MESSAGE + "\"}");
        E2ee friendKeys;
        try {
            friendKeys = E2eePeer.open(http, base, ft, f.getAsJsonObject("user").get("id").getAsLong());
            friendKeys.send(conv, UUID.randomUUID().toString(), "Want to go mining?", null).get(20, TimeUnit.SECONDS);
        } catch (Exception e) { throw new RuntimeException(e); }
        check.accept(waitFor(() -> hasNotification("messages", "Want to go mining?"), 100), "message arrived live while the phone was closed");
        ctx.waitTicks(2);
        ctx.takeScreenshot("craftphone-11-live-message-toast");

        ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(""); PhoneOS.get().open("messages", String.valueOf(conv)); });
        ctx.waitTicks(30);
        ctx.getInput().typeChars("Yes! Meet at spawn");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        boolean delivered = false;
        for (int i = 0; i < 100 && !delivered; i++) {
            ctx.waitTick();
            if (i % 10 == 0) delivered = friendKeys.reveal(call("GET", messages, ft, null)).join().toString().contains("Yes! Meet at spawn");
        }
        check.accept(delivered, "reply typed in the phone's Messages app reached the other user");
        String onServer = call("GET", messages, ft, null).toString();
        check.accept(onServer.contains(LeakCheck.OLD_PLAIN_MESSAGE) && !onServer.contains("mining") && !onServer.contains("spawn"), "the server only has the old message in readable form");
        check.accept(call("POST", messages, ft, "{\"clientId\":\"" + UUID.randomUUID() + "\",\"body\":\"downgrade\"}").toString().contains("encryption_required"),
                "the server refuses an unencrypted message in the encrypted chat");
        ctx.waitTicks(5);
        ctx.takeScreenshot("craftphone-12-live-chat");
        new LiveCallCheck(ctx, base, check, log, ft, conv, myId, friendKeys).run();
        if (!new ServerChatCheck(ctx, base, check).run(myId)) log.accept("SKIP server chat checks (the relay has no account " + ServerChatCheck.SERVER + ", see e2ee-test.sh)");
        TwoClients.forgetKey(ctx); // before the gifts check, which signs out
        new GiftsCheck(ctx, base, check, log, ft, f.getAsJsonObject("user").get("id").getAsLong(), myId).run();
        friendKeys.close();
        ctx.runOnClient(c -> PhoneOS.get().backend().logout());
        check.accept(ctx.computeOnClient(c -> !PhoneOS.get().backend().signedIn() && !new BackendClient(PhoneOS.get()).signedIn()),
                "signing out removes the saved session (a fresh client is signed out)");
        new SecurityCheck(ctx, check, base).run();
        ctx.runOnClient(c -> { PhoneOS.get().settings().backendUrl = "http://localhost:8080"; PhoneOS.get().saveSettings(); });
        ctx.setScreen(() -> null);
        log.accept("Live backend checks done against " + base);
    }
}
