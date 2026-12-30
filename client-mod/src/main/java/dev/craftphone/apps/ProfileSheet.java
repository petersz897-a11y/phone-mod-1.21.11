package dev.craftphone.apps;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.net.BackendClient;
import dev.craftphone.net.ServerChat;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.SkinFaces;
import dev.craftphone.ui.Ui;

import java.util.concurrent.CompletableFuture;

/** A player's profile with every friend action. Shared by Discover and Friends. */
final class ProfileSheet {
    private final PhoneOS os = PhoneOS.get();
    private final dev.craftphone.app.Scroll scroll = new dev.craftphone.app.Scroll();
    private JsonObject user;
    private JsonArray mutuals = new JsonArray();
    private boolean showMutuals;
    private Long incomingId, outgoingId;
    private String message;

    boolean open() { return user != null; }
    void close() { user = null; }
    long userId() { return user == null ? -1 : user.get("id").getAsLong(); }

    void scroll(double amount) { scroll.scroll(amount); }

    void show(JsonObject u) {
        scroll.toTop();
        user = u;
        message = null;
        showMutuals = false;
        mutuals = new JsonArray();
        refresh();
    }

    void refresh() {
        if (user == null) return;
        long id = userId();
        BackendClient b = os.backend();
        b.get("/api/v1/users/" + id).whenComplete((r, e) -> {
            if (e != null) message = BackendClient.message(e);
            else if (user != null && userId() == id) user = r.getAsJsonObject();
        });
        b.get("/api/v1/users/" + id + "/mutuals").whenComplete((r, e) -> { if (e == null) mutuals = r.getAsJsonArray(); });
        b.get("/api/v1/friends/requests").whenComplete((r, e) -> {
            if (e != null) return;
            incomingId = outgoingId = null;
            for (JsonElement x : r.getAsJsonObject().getAsJsonArray("incoming"))
                if (x.getAsJsonObject().getAsJsonObject("from").get("id").getAsLong() == id) incomingId = x.getAsJsonObject().get("id").getAsLong();
            for (JsonElement x : r.getAsJsonObject().getAsJsonArray("outgoing"))
                if (x.getAsJsonObject().getAsJsonObject("to").get("id").getAsLong() == id) outgoingId = x.getAsJsonObject().get("id").getAsLong();
        });
    }

    private void act(CompletableFuture<JsonElement> f, String ok) {
        f.whenComplete((r, e) -> { message = e != null ? BackendClient.message(e) : ok; refresh(); });
    }

    private void call(long id) {
        JsonObject b = new JsonObject();
        b.addProperty("userId", id);
        os.backend().post("/api/v1/conversations/direct", b).whenComplete((r, e) -> {
            if (e != null) message = BackendClient.message(e);
            else os.calls().start(r.getAsJsonObject().get("id").getAsLong());
        });
    }

    /** Small avatar: the Minecraft face for verified accounts, otherwise an initial. */
    static void avatar(Ui ui, JsonObject u, int x, int y, int size) {
        String uuid = AccountApp.str(u, "minecraftUuid");
        if (u.has("minecraftVerified") && u.get("minecraftVerified").getAsBoolean() && !uuid.isEmpty()) {
            SkinFaces.draw(ui.ctx, uuid, x, y, size);
            return;
        }
        Gfx.round(ui.ctx, new Rect(x, y, size, size), size / 2, ui.theme.accent());
        String name = AccountApp.str(u, "displayName");
        ui.centered(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(), x + size / 2, y + (size - 8) / 2, Ui.contrastOn(ui.theme.accent()));
    }

    void render(Ui ui, Rect a) {
        JsonObject u = user;
        long id = userId();
        Rect body = AppHeader.draw(ui, a, "Profile", this::close, null, null);
        ui.scrollClip(body, scroll);
        int x = body.x() + 8, w = body.w() - 16, y = body.y() - scroll.offset(), top = y;
        avatar(ui, u, x, y, 24);
        ui.scaled(ui.trim(AccountApp.str(u, "displayName"), (int) ((w - 30) / 1.3f)), x + 30, y + 1, 1.3f, ui.theme.text());
        ui.muted("@" + AccountApp.str(u, "username"), x + 30, y + 14);
        y += 30;
        boolean verified = u.has("minecraftVerified") && u.get("minecraftVerified").getAsBoolean();
        boolean server = ServerChat.isServer(u);
        if (server) y += ui.wrapped("A Minecraft server. Its players write from this one account; their names are what the server says.", x, y, w, ui.theme.muted()) + 1;
        else if (verified) y += ui.wrapped("✔ Minecraft: " + AccountApp.str(u, "minecraftName"), x, y, w, ui.theme.success()) + 1;
        else y += ui.wrapped("Minecraft not linked", x, y, w, ui.theme.muted()) + 1;
        String status = PresenceText.status(u), msg = AccountApp.str(u, "statusMessage");
        y += ui.wrapped("PhoneOS: " + status + (msg.isEmpty() ? "" : " - " + msg), x, y, w, ui.theme.text()) + 1;
        String mc = PresenceText.minecraft(u);
        y += ui.wrapped(mc == null ? "Minecraft: hidden or offline" : mc, x, y, w, mc == null ? ui.theme.muted() : ui.theme.text()) + 1;
        if (u.has("usingCraftPhone") && u.get("usingCraftPhone").getAsBoolean()) y += ui.wrapped("Using PhoneOS right now", x, y, w, ui.theme.muted()) + 1;
        if (!AccountApp.str(u, "bio").isEmpty()) y += ui.wrapped(AccountApp.str(u, "bio"), x, y + 2, w, ui.theme.muted()) + 4;
        if (u.has("mutualFriends") && u.get("mutualFriends").getAsLong() > 0) {
            long n = u.get("mutualFriends").getAsLong();
            ui.button(new Rect(x, y + 2, w, 14), n + " mutual friend" + (n == 1 ? "" : "s") + (showMutuals ? "  ^" : "  v"), () -> showMutuals = !showMutuals);
            y += 18;
            if (showMutuals) for (JsonElement m : mutuals) { ui.fit("  " + AccountApp.str(m.getAsJsonObject(), "displayName"), x, y, w, ui.theme.muted()); y += 10; }
        }
        y += 4;
        String rel = AccountApp.str(u, "relationship");
        BackendClient b = os.backend();
        switch (rel) {
            case "friend" -> {
                ui.button(new Rect(x, y, w, 16), "Message", true, () -> { close(); os.open("messages", "user:" + id); }); y += 19;
                if (!server) {
                    ui.button(new Rect(x, y, w, 16), "Call", () -> call(id)); y += 19;
                    ui.button(new Rect(x, y, w, 16), "Send a gift", () -> { close(); os.open("gifts", "user:" + id); }); y += 19;
                }
                ui.button(new Rect(x, y, w, 16), "Remove friend", () -> act(b.delete("/api/v1/friends/" + id), "Removed.")); y += 19;
            }
            case "requested" -> {
                ui.muted("Friend request sent", x, y + 3); y += 13;
                if (outgoingId != null) { long r = outgoingId; ui.button(new Rect(x, y, w, 16), "Cancel request", () -> act(b.delete("/api/v1/friends/requests/" + r), "Request cancelled.")); y += 19; }
            }
            case "incoming" -> {
                if (incomingId != null) {
                    long r = incomingId;
                    int bw = (w - 4) / 2;
                    ui.button(new Rect(x, y, bw, 16), "Accept", true, () -> act(b.post("/api/v1/friends/requests/" + r + "/accept", null), "Friend added."));
                    ui.button(new Rect(x + bw + 4, y, bw, 16), "Decline", () -> act(b.post("/api/v1/friends/requests/" + r + "/reject", null), "Declined."));
                    y += 19;
                }
            }
            case "none" -> {
                JsonObject req = new JsonObject();
                req.addProperty("userId", id);
                ui.button(new Rect(x, y, w, 16), "Add friend", true, () -> act(b.post("/api/v1/friends/requests", req), "Friend request sent."));
                y += 19;
            }
            default -> { }
        }
        if (!rel.equals("self")) {
            boolean blocked = rel.equals("blocked");
            ui.button(new Rect(x, y, w, 16), blocked ? "Unblock" : "Block",
                    () -> act(blocked ? b.delete("/api/v1/blocks/" + id) : b.post("/api/v1/blocks/" + id, null), blocked ? "Unblocked." : "Blocked."));
            y += 19;
            JsonObject rep = new JsonObject();
            rep.addProperty("targetUserId", id);
            rep.addProperty("reason", "Reported from profile");
            ui.button(new Rect(x, y, w, 16), "Report", () -> act(b.post("/api/v1/reports", rep), "Report sent to moderators."));
            y += 19;
        }
        if (message != null) y += ui.wrapped(message, x, y + 4, w, ui.theme.accent()) + 4;
        scroll.measure(y - top + 8, body.h());
        ui.setClip(a);
    }
}
