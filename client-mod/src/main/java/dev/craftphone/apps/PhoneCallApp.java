package dev.craftphone.apps;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.net.BackendClient;
import dev.craftphone.net.ServerChat;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.List;

/** Call history and contacts. Calls go to friends (direct) or to a group from its chat. */
public final class PhoneCallApp extends PhoneApp {
    private final Scroll scroll = new Scroll();
    private JsonArray history = new JsonArray();
    private int tab; // 0 recents, 1 contacts
    private String message;

    @Override public void onOpen() {
        if (!os.backend().signedIn()) return;
        FriendsApp.loadFriends(null);
        os.backend().get("/api/v1/calls").whenComplete((r, e) -> {
            if (e != null) message = BackendClient.message(e);
            else history = r.getAsJsonArray();
        });
    }

    private void callFriend(long userId) { callFriend(userId, false); }

    private void callFriend(long userId, boolean video) {
        JsonObject b = new JsonObject();
        b.addProperty("userId", userId);
        os.backend().post("/api/v1/conversations/direct", b).whenComplete((r, e) -> {
            if (e != null) { message = BackendClient.message(e); return; }
            os.calls().start(r.getAsJsonObject().get("id").getAsLong(), video);
        });
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Phone", null, null, null);
        if (!os.backend().signedIn()) {
            AppHeader.empty(ui, body, "Sign in to call friends", "Calls need a CraftPhone account. Open Account to sign in.");
            ui.button(new Rect(body.x() + 20, body.bottom() - 30, body.w() - 40, 16), "Open Account", true, () -> os.open("profile"));
            return;
        }
        String[] tabs = {"Recents", "Contacts"};
        int tw = (body.w() - 16) / 2;
        for (int i = 0; i < 2; i++) {
            Rect r = new Rect(body.x() + 8 + i * tw, body.y(), tw - 2, 14);
            int idx = i;
            if (tab == i) Gfx.round(ui.ctx, r, 7, ui.theme.accent());
            ui.fit(tabs[i], r, tab == i ? Ui.contrastOn(ui.theme.accent()) : ui.theme.muted());
            ui.onClick(r, () -> { tab = idx; scroll.toTop(); });
        }
        Rect list = new Rect(body.x(), body.y() + 18, body.w(), body.h() - 30);
        String foot = os.calls().lastError() != null && !os.calls().active() ? os.calls().lastError() : message;
        if (foot != null) ui.fit(foot, body.x() + 8, body.bottom() - 10, body.w() - 16, ui.theme.muted());
        ui.setClip(list);
        int y = list.y() - scroll.offset(), count = 0;
        if (tab == 0) {
            long me = os.backend().myId();
            if (history.isEmpty()) AppHeader.empty(ui, list, "No calls yet", "Call a friend from Contacts or from a chat.");
            for (JsonElement e : history) {
                JsonObject c = e.getAsJsonObject();
                boolean missed = c.get("missed").getAsBoolean(), outgoing = c.get("outgoing").getAsBoolean();
                JsonObject starter = c.has("startedBy") && c.get("startedBy").isJsonObject() ? c.getAsJsonObject("startedBy") : null;
                String who = outgoing ? "Outgoing call" : starter == null ? "Call" : starter.get("displayName").getAsString();
                long dur = c.get("durationMs").getAsLong();
                String sub = (missed ? "Missed" : outgoing ? "Outgoing" : "Incoming") + (dur > 0 ? " - " + (dur / 60000) + "m " + (dur / 1000 % 60) + "s" : "");
                Rect r = new Rect(list.x() + 8, y, list.w() - 16, 28);
                long conv = c.get("conversationId").getAsLong();
                ui.row(r, who, sub, PhoneScreen.ago(c.get("createdAt").getAsLong()), () -> { if (!os.calls().active()) os.calls().start(conv); });
                if (missed) Gfx.circle(ui.ctx, r.x() + 3, r.cy(), 2, ui.theme.danger());
                y += 31;
                count++;
            }
            scroll.measure(count * 31, list.h());
        } else {
            List<JsonElement> friends = FriendsApp.cachedFriends().stream().filter(f -> !ServerChat.isServer(f.getAsJsonObject().getAsJsonObject("user"))).toList();
            if (friends.isEmpty()) AppHeader.empty(ui, list, "No contacts", "Add friends in the Friends app.");
            for (JsonElement f : friends) {
                JsonObject u = f.getAsJsonObject().getAsJsonObject("user");
                long id = u.get("id").getAsLong();
                boolean online = u.has("online") && u.get("online").getAsBoolean();
                Rect r = new Rect(list.x() + 8, y, list.w() - 16, 22);
                ui.row(r, "   " + AccountApp.str(u, "displayName"), null, null, null);
                Gfx.circle(ui.ctx, r.x() + 8, r.cy(), 3, online ? ui.theme.success() : ui.theme.muted());
                if (!os.calls().active()) {
                    ui.button(new Rect(r.right() - 34, r.y() + 4, 30, 14), "Call", true, () -> callFriend(id));
                    ui.button(new Rect(r.right() - 70, r.y() + 4, 33, 14), "Video", true, () -> callFriend(id, true));
                }
                y += 25;
                count++;
            }
            scroll.measure(count * 25, list.h());
        }
        ui.setClip(a);
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
