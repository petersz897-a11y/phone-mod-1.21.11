package dev.craftphone.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.apps.GiftsApp;
import dev.craftphone.os.PhoneOS;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The Gifts app driven with real clicks against the live backend, with the friend acting over HTTP: catalogue,
 * inventory, choosing gift/recipient/message, sending, history, receiving, and every failure path (server
 * unreachable, unknown and non-friend recipients, blocked, duplicate clicks, retries, rate limit, expired session).
 * A failed transfer must never show success, and a retry must reuse the same idempotency key.
 */
final class GiftsCheck {
    private final ClientGameTestContext ctx;
    private final String base, friendToken;
    private final long friendId, myId;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private final HttpClient http = HttpClient.newHttpClient();

    GiftsCheck(ClientGameTestContext ctx, String base, BiConsumer<Boolean, String> check, Consumer<String> log, String friendToken, long friendId, long myId) {
        this.ctx = ctx; this.base = base; this.check = check; this.log = log; this.friendToken = friendToken; this.friendId = friendId; this.myId = myId;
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

    private GiftsApp app() { return (GiftsApp) PhoneOS.get().currentApp(); }

    private boolean waitFor(BooleanSupplier onClient, int maxTicks) { return TwoClients.waitFor(ctx, onClient, maxTicks); }

    /** Transfers from the phone user to the friend of one gift, as the server records them. */
    private int receivedByFriend(String giftId) {
        int n = 0;
        for (JsonElement e : call("GET", "/api/v1/gifts/history", friendToken, null).getAsJsonArray()) {
            JsonObject t = e.getAsJsonObject();
            if (t.getAsJsonObject("from").get("id").getAsLong() == myId && t.get("giftId").getAsString().equals(giftId)) n++;
        }
        return n;
    }

    private String message() { return ctx.computeOnClient(c -> String.valueOf(app().message())); }

    /** Picks a gift, a recipient (or a target set directly) and presses Send with the mouse; waits for the answer. */
    private void sendWithClicks(String giftId, Long recipientClick, String note) {
        if (TwoClients.click(ctx, "tab:Collection")) ctx.waitTicks(2);
        check.accept(TwoClients.click(ctx, "gift:" + giftId), "clicked the " + giftId + " in the collection");
        if (recipientClick != null) check.accept(TwoClients.click(ctx, "recipient:" + recipientClick), "picked the friend as recipient");
        if (note != null) {
            TwoClients.click(ctx, "gift-note");
            ctx.getInput().typeChars(note);
        }
        check.accept(TwoClients.click(ctx, "Send gift"), "pressed Send gift");
        waitFor(() -> !app().sending(), 100);
        ctx.waitTicks(3);
    }

    /** A server that accepts but never answers keeps the send in flight: the button must stay disabled and send nothing more. */
    private void slowServerKeepsSendDisabled() {
        java.util.List<java.net.Socket> open = new java.util.concurrent.CopyOnWriteArrayList<>();
        try (java.net.ServerSocket hang = new java.net.ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress())) {
            Thread acceptor = new Thread(() -> { try { while (true) open.add(hang.accept()); } catch (Exception ignored) { } }, "gift-test-hang");
            acceptor.setDaemon(true);
            acceptor.start();
            TwoClients.click(ctx, "gift:star");
            TwoClients.click(ctx, "recipient:" + friendId);
            ctx.runOnClient(c -> PhoneOS.get().settings().backendUrl = "http://127.0.0.1:" + hang.getLocalPort());
            var send = ctx.computeOnClient(c -> dev.craftphone.ui.Ui.lastButton("Send gift"));
            check.accept(TwoClients.click(ctx, "Send gift"), "send pressed against a server that does not answer");
            ctx.waitTicks(5);
            check.accept(ctx.computeOnClient(c -> app().sending()) && ctx.computeOnClient(c -> dev.craftphone.ui.Ui.lastButton("Send gift") == null
                    && dev.craftphone.ui.Ui.lastButton("Sending...") == null), "while the request is in flight the button reads Sending... and is not clickable");
            double scale = ctx.computeOnClient(c -> c.getWindow().getScaleFactor());
            ctx.getInput().setCursorPos((send.cx() + 0.5) * scale, (send.cy() + 0.5) * scale);
            for (int i = 0; i < 3; i++) { ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT); ctx.waitTick(); }
            ctx.waitTicks(5);
            check.accept(open.size() == 1, "extra clicks while sending made no new request (" + open.size() + " connection)");
            ctx.takeScreenshot("craftphone-67-gifts-sending");
            for (java.net.Socket so : open) so.close(); // the server goes away: the request fails
            waitFor(() -> !app().sending(), 300);
            ctx.waitTicks(3);
            check.accept(!ctx.computeOnClient(c -> app().sentOk()) && !"Gift sent!".equals(message()), "a send that never completed shows an error, not success (" + message() + ")");
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
        finally { ctx.runOnClient(c -> PhoneOS.get().settings().backendUrl = base); }
        ctx.runOnClient(c -> app().back());
    }

    void run() {
        TwoClients.openPhone(ctx, "gifts", null);
        check.accept(waitFor(() -> app().catalogSize() > 0 && app().owned("rose") > 0, 100), "Gifts: catalogue and inventory loaded from the server");
        int roses = ctx.computeOnClient(c -> app().owned("rose"));
        ctx.takeScreenshot("craftphone-60-gifts-collection");

        // Happy path: gift, recipient, message, confirm, success, inventory and history refresh.
        int friendRosesBefore = receivedByFriend("rose");
        sendWithClicks("rose", friendId, "Enjoy!");
        check.accept("Gift sent!".equals(message()) && ctx.computeOnClient(c -> app().sentOk()), "success shown after the server confirmed: " + message());
        check.accept(receivedByFriend("rose") == friendRosesBefore + 1, "the friend received exactly one rose");
        check.accept(waitFor(() -> app().owned("rose") == roses - 1, 60), "inventory refreshed: roses " + roses + " -> " + ctx.computeOnClient(c -> app().owned("rose")));
        ctx.takeScreenshot("craftphone-61-gifts-sent");
        check.accept(TwoClients.click(ctx, "tab:History"), "History tab");
        check.accept(waitFor(() -> app().history().toString().contains("Enjoy!"), 60), "history lists the sent rose with its message");
        ctx.takeScreenshot("craftphone-62-gifts-history");
        TwoClients.click(ctx, "tab:Collection");

        // Receiving while the app is open: notification and inventory update live.
        int hearts = ctx.computeOnClient(c -> app().owned("heart"));
        call("POST", "/api/v1/gifts/send", friendToken, "{\"toUserId\":" + myId + ",\"giftId\":\"heart\",\"message\":\"for you\",\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}");
        check.accept(waitFor(() -> TwoClients.hasNotification("sent you Heart"), 100), "received gift arrived as a notification");
        check.accept(waitFor(() -> app().owned("heart") == hearts + 1, 100), "inventory updated live while the app is open (hearts " + hearts + " -> " + (hearts + 1) + ")");

        // Duplicate clicks: the button is disabled while sending, and only one star leaves.
        int stars = receivedByFriend("star");
        check.accept(TwoClients.click(ctx, "gift:star"), "picked a star");
        TwoClients.click(ctx, "recipient:" + friendId);
        var send = ctx.computeOnClient(c -> dev.craftphone.ui.Ui.lastButton("Send gift"));
        double scale = ctx.computeOnClient(c -> c.getWindow().getScaleFactor());
        ctx.getInput().setCursorPos((send.cx() + 0.5) * scale, (send.cy() + 0.5) * scale);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        boolean disabled = ctx.computeOnClient(c -> app().sending()) && TwoClients.waitFor(ctx, () -> dev.craftphone.ui.Ui.lastButton("Sending...") == null, 2);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        waitFor(() -> !app().sending(), 100);
        ctx.waitTicks(10);
        check.accept(receivedByFriend("star") == stars + 1, "three fast clicks sent exactly one star (in-flight disabled seen: " + disabled + ")");
        slowServerKeepsSendDisabled();

        // Server unreachable: catalogue error with Retry, and a failed send that a retry finishes with the same key.
        ctx.runOnClient(c -> PhoneOS.get().settings().backendUrl = "http://127.0.0.1:1");
        ctx.runOnClient(c -> { PhoneOS.get().closeApp("gifts"); PhoneOS.get().open("gifts"); });
        check.accept(waitFor(() -> dev.craftphone.ui.Ui.lastButton("Retry") != null, 100), "server down: 'Couldn't load gifts' with a Retry button");
        ctx.takeScreenshot("craftphone-63-gifts-offline");
        ctx.runOnClient(c -> PhoneOS.get().settings().backendUrl = base);
        check.accept(TwoClients.click(ctx, "Retry"), "Retry clicked");
        check.accept(waitFor(() -> app().catalogSize() > 0, 100), "Retry loaded the catalogue");
        waitFor(() -> app().owned("heart") > 0, 60);
        int heartsFromMe = receivedByFriend("heart");
        TwoClients.click(ctx, "gift:heart");
        TwoClients.click(ctx, "recipient:" + friendId);
        ctx.runOnClient(c -> PhoneOS.get().settings().backendUrl = "http://127.0.0.1:1");
        check.accept(TwoClients.click(ctx, "Send gift"), "send pressed while the server is unreachable");
        waitFor(() -> !app().sending(), 200);
        String failKey = ctx.computeOnClient(c -> app().pendingKey());
        check.accept(message().contains("No PhoneOS server is running") && !ctx.computeOnClient(c -> app().sentOk()), "unreachable: useful error, no success (" + message() + ")");
        ctx.runOnClient(c -> PhoneOS.get().settings().backendUrl = base);
        check.accept(TwoClients.click(ctx, "Send gift"), "retried");
        String retryKey = ctx.computeOnClient(c -> app().pendingKey()); // still set while the retry is in flight, cleared after success
        waitFor(() -> !app().sending(), 100);
        ctx.waitTicks(3);
        check.accept(failKey != null && (retryKey == null || failKey.equals(retryKey)), "the retry reused the idempotency key of the failed send");
        check.accept("Gift sent!".equals(message()) && receivedByFriend("heart") == heartsFromMe + 1, "retry succeeded and exactly one heart was sent");

        // Recipients that can't receive: unknown user, a stranger.
        String stranger = "stranger_" + UUID.randomUUID().toString().substring(0, 6);
        long strangerId = call("POST", "/api/v1/auth/register", null, "{\"username\":\"" + stranger + "\",\"displayName\":\"Stranger\",\"password\":\"stranger-pass-1\"}")
                .getAsJsonObject().getAsJsonObject("user").get("id").getAsLong();
        for (long target : new long[]{999_999_999L, strangerId}) {
            int before = ctx.computeOnClient(c -> app().owned("rose"));
            TwoClients.click(ctx, "gift:rose");
            ctx.runOnClient(c -> app().openTarget("user:" + target));
            ctx.waitTicks(2);
            ctx.takeScreenshot("craftphone-64-gifts-not-friend");
            check.accept(TwoClients.click(ctx, "Send gift"), "send to user " + target);
            waitFor(() -> !app().sending(), 100);
            ctx.waitTicks(3);
            check.accept(message().contains("only send gifts to friends") && !ctx.computeOnClient(c -> app().sentOk()),
                    (target == strangerId ? "not a friend" : "unknown user") + ": refused with a clear error, no success (" + message() + ")");
            check.accept(ctx.computeOnClient(c -> app().owned("rose")) == before, "nothing left the inventory");
            ctx.runOnClient(c -> app().back());
        }

        // Blocked by the recipient.
        call("POST", "/api/v1/blocks/" + myId, friendToken, null);
        int roseCount = receivedByFriend("rose");
        TwoClients.click(ctx, "gift:rose");
        ctx.runOnClient(c -> app().openTarget("user:" + friendId));
        TwoClients.click(ctx, "Send gift");
        waitFor(() -> !app().sending(), 100);
        ctx.waitTicks(3);
        check.accept(message().contains("only send gifts to friends") && receivedByFriend("rose") == roseCount && !ctx.computeOnClient(c -> app().sentOk()),
                "blocked by the recipient: refused, nothing sent (" + message() + ")");

        // Rate limit: 20 sends a minute; the 21st is refused and explained.
        ctx.runOnClient(c -> {
            for (int i = 0; i < 20; i++) {
                JsonObject b = new JsonObject();
                b.addProperty("toUserId", friendId); b.addProperty("giftId", "no_such_gift"); b.addProperty("idempotencyKey", UUID.randomUUID().toString());
                PhoneOS.get().backend().post("/api/v1/gifts/send", b);
            }
        });
        ctx.waitTicks(40);
        TwoClients.click(ctx, "Send gift");
        waitFor(() -> !app().sending(), 100);
        ctx.waitTicks(3);
        check.accept(message().contains("Too many requests") && !ctx.computeOnClient(c -> app().sentOk()), "rate limited: explained, no success (" + message() + ")");
        ctx.takeScreenshot("craftphone-65-gifts-rate-limited");

        // Expired session: the server revokes it; the next send signs the phone out with a clear message.
        ctx.runOnClient(c -> PhoneOS.get().backend().post("/api/v1/auth/logout", null));
        ctx.waitTicks(20);
        // With an encrypted chat the server tells the user's devices about the sign-out, so the phone may already know, or learn it just before the click.
        boolean pressed = TwoClients.click(ctx, "Send gift");
        check.accept(pressed || !ctx.computeOnClient(c -> PhoneOS.get().backend().signedIn()), pressed ? "pressed Send gift with a revoked session" : "signed out at once: no gift can be sent any more");
        check.accept(waitFor(() -> !PhoneOS.get().backend().signedIn(), 100), "revoked session: the phone signs out instead of failing forever");
        ctx.waitTicks(3);
        check.accept(message().equals("null") && !ctx.computeOnClient(c -> app().sentOk()), "expired session: the app started afresh, nothing of the account is left and no success is shown");
        check.accept(ctx.computeOnClient(c -> String.valueOf(PhoneOS.get().backend().lastError())).contains("Session expired"), "the sign-in screen says why");
        ctx.takeScreenshot("craftphone-66-gifts-session-expired");
        ctx.runOnClient(c -> PhoneOS.get().closeApp("gifts"));
        log.accept("Gifts checks done");
    }
}
