package dev.craftphone.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.e2ee.E2ee;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Ui;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * A chat between the phone and a Minecraft server's account, which this test plays over plain HTTP. The plugin itself is
 * tested against the same relay in server-plugin. Needs the relay to have the server account below (e2ee-test.sh).
 */
final class ServerChatCheck {
    static final String SERVER = "GameTestSMP", SECRET = "only-for-game-tests-0123456789";
    private final ClientGameTestContext ctx;
    private final String base;
    private final BiConsumer<Boolean, String> check;
    private final HttpClient http = HttpClient.newHttpClient();
    private String token;

    ServerChatCheck(ClientGameTestContext ctx, String base, BiConsumer<Boolean, String> check) { this.ctx = ctx; this.base = base; this.check = check; }

    private JsonElement call(String method, String path, String body) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
            if (token != null) b.header("Authorization", "Bearer " + token);
            String r = http.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body();
            return r.isBlank() ? new JsonObject() : JsonParser.parseString(r);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private boolean button(String label) { return ctx.computeOnClient(c -> Ui.lastButton(label) != null); }

    private boolean notified(String text) { return ctx.computeOnClient(c -> PhoneOS.get().notifications().all().stream().anyMatch(n -> (n.title() + " " + n.body()).contains(text))); }

    /** How far the phone told the server that messages arrived. */
    private long confirmed(long phone) {
        for (JsonElement c : call("GET", "/api/v1/conversations", null).getAsJsonArray()) for (JsonElement m : c.getAsJsonObject().getAsJsonArray("members"))
            if (m.getAsJsonObject().get("id").getAsLong() == phone) return m.getAsJsonObject().get("deliveredSeq").getAsLong();
        return -1;
    }

    /** False when the relay under test has no such server account. */
    boolean run(long phone) {
        JsonObject login = call("POST", "/api/v1/auth/login", "{\"username\":\"" + SERVER + "\",\"password\":\"" + SECRET + "\"}").getAsJsonObject();
        if (!login.has("accessToken")) return false;
        token = login.get("accessToken").getAsString();
        long server = login.getAsJsonObject("user").get("id").getAsLong();
        try (E2ee keys = E2eePeer.open(http, base, token, server)) { chat(phone, server, keys); }
        catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw new IllegalStateException(e); }
        return true;
    }

    private JsonObject say(E2ee keys, long conv, String text) throws Exception { return keys.send(conv, UUID.randomUUID().toString(), text, null).get(20, TimeUnit.SECONDS); }

    private void chat(long phone, long server, E2ee keys) throws Exception {
        call("POST", "/api/v1/friends/requests", "{\"userId\":" + phone + "}");
        ctx.waitTicks(10);
        ctx.runOnClient(c -> PhoneOS.get().backend().get("/api/v1/friends/requests").thenAccept(r -> PhoneOS.get().backend().post("/api/v1/friends/requests/"
                + r.getAsJsonObject().getAsJsonArray("incoming").get(0).getAsJsonObject().get("id").getAsLong() + "/accept", null)));
        ctx.waitTicks(20);
        long conv = call("POST", "/api/v1/conversations/direct", "{\"userId\":" + phone + "}").getAsJsonObject().get("id").getAsLong();

        ctx.setScreen(() -> null); // the phone is put away
        JsonObject first = say(keys, conv, "[Steve@" + SERVER + "] Are you coming over?");
        for (int i = 0; i < 100 && confirmed(phone) < first.get("seq").getAsLong(); i++) ctx.waitTick();
        check.accept(confirmed(phone) >= first.get("seq").getAsLong(), "server chat: the phone confirms a message although it is put away");
        check.accept(notified("Are you coming over?"), "server chat: the message is shown as a notification");

        TwoClients.openPhone(ctx, "messages", String.valueOf(conv));
        ctx.waitTicks(30);
        check.accept(!button("Call") && !button("Video"), "server chat: no call buttons, a server can't answer calls");
        ctx.getInput().typeChars("On my way");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        long seq = 0;
        for (int i = 0; i < 100 && seq == 0; i++) {
            ctx.waitTick();
            if (i % 10 == 0) for (JsonElement m : keys.reveal(call("GET", "/api/v1/conversations/" + conv + "/messages", null)).get(20, TimeUnit.SECONDS).getAsJsonArray())
                if (m.getAsJsonObject().get("body").getAsString().equals("On my way")) seq = m.getAsJsonObject().get("seq").getAsLong();
        }
        check.accept(seq > 0, "server chat: the answer typed on the phone can be read by the server");
        ctx.takeScreenshot("craftphone-70-server-chat-waiting");
        call("POST", "/api/v1/conversations/" + conv + "/delivered", "{\"seq\":" + seq + "}");
        ctx.waitTicks(20);
        ctx.takeScreenshot("craftphone-71-server-chat-reached");

        TwoClients.click(ctx, "message:" + seq);
        ctx.waitTicks(3);
        check.accept(button("Delete for everyone") && !button("Edit"), "server chat: a sent message can't be edited, the player has seen it");
        TwoClients.click(ctx, "Cancel");
        ctx.waitTicks(3);
        check.accept(TwoClients.click(ctx, "message:" + first.get("seq").getAsLong()), "server chat: opened the message's menu");
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-72-server-chat-menu");
        check.accept(TwoClients.click(ctx, "Mute player"), "server chat: muted one player of the server");
        ctx.waitTicks(5);
        say(keys, conv, "[Steve@" + SERVER + "] muted words");
        say(keys, conv, "[Bob@" + SERVER + "] hello from Bob");
        ctx.setScreen(() -> null);
        say(keys, conv, "[Steve@" + SERVER + "] more muted words");
        say(keys, conv, "[Bob@" + SERVER + "] Bob again");
        for (int i = 0; i < 100 && !notified("Bob again"); i++) ctx.waitTick();
        check.accept(notified("Bob again") && !notified("muted words"), "server chat: only the muted player is silent");
        TwoClients.openPhone(ctx, "messages", String.valueOf(conv));
        ctx.waitTicks(30);
        ctx.takeScreenshot("craftphone-73-server-chat-muted");
        TwoClients.click(ctx, "Encryption status");
        ctx.waitTicks(20);
        ctx.takeScreenshot("craftphone-74-server-chat-encryption");
        ctx.runOnClient(c -> { PhoneOS.get().settings().mutedServerPlayers.clear(); PhoneOS.get().saveSettings(); });
    }
}
