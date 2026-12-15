package dev.craftphone.apps;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.net.BackendClient;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Virtual cosmetic gifts. Free only: no real money, no random rewards. Ownership and transfers are decided by
 * the server; the phone only asks. Each send carries an idempotency key so a retry cannot send twice.
 */
public final class GiftsApp extends PhoneApp {
    private final Scroll scroll = new Scroll();
    private final TextInput note = new TextInput(120, false).placeholder("Add a message (optional)");
    private JsonArray catalog = new JsonArray(), history = new JsonArray();
    private final Map<String, Integer> owned = new HashMap<>();
    private int tab; // 0 inventory, 1 history
    private JsonObject selected;
    private long recipient = -1;
    private String sendKey, message, nextDaily;
    private boolean sending;
    private long animStart;
    private JsonObject animGift;

    @Override public void onOpen() { if (os.backend().signedIn()) reload(); }

    @Override public void openTarget(String target) {
        if (target != null && target.startsWith("user:")) recipient = Long.parseLong(target.substring(5));
    }

    private void reload() {
        os.backend().get("/api/v1/gifts/catalog").whenComplete((r, e) -> { if (e == null) catalog = r.getAsJsonArray(); else message = BackendClient.message(e); });
        os.backend().get("/api/v1/gifts/inventory").whenComplete((r, e) -> {
            if (e != null) return;
            JsonObject inv = r.getAsJsonObject();
            owned.clear();
            for (JsonElement i : inv.getAsJsonArray("items")) owned.put(i.getAsJsonObject().get("giftId").getAsString(), i.getAsJsonObject().get("count").getAsInt());
            nextDaily = inv.has("nextDailyAt") && !inv.get("nextDailyAt").isJsonNull() ? until(inv.get("nextDailyAt").getAsLong()) : null;
        });
        os.backend().get("/api/v1/gifts/history").whenComplete((r, e) -> { if (e == null) history = r.getAsJsonArray(); });
        FriendsApp.loadFriends(null);
    }

    private static String until(long at) {
        long m = Math.max(1, (at - System.currentTimeMillis()) / 60_000);
        return m >= 60 ? (m / 60) + "h " + (m % 60) + "m" : m + "m";
    }

    private void claimDaily() {
        os.backend().post("/api/v1/gifts/daily", null).whenComplete((r, e) -> {
            message = e != null ? BackendClient.message(e) : "Daily gifts added to your collection.";
            reload();
        });
    }

    private void send() {
        if (sending || selected == null || recipient < 0) return;
        if (sendKey == null) sendKey = UUID.randomUUID().toString(); // reused if this exact send is retried
        JsonObject b = new JsonObject();
        b.addProperty("toUserId", recipient);
        b.addProperty("giftId", selected.get("id").getAsString());
        b.addProperty("message", note.get().strip());
        b.addProperty("idempotencyKey", sendKey);
        sending = true;
        JsonObject gift = selected;
        os.backend().post("/api/v1/gifts/send", b).whenComplete((r, e) -> {
            sending = false;
            if (e != null) { message = BackendClient.message(e); return; } // keep sendKey: a retry is the same send
            sendKey = null;
            note.clear();
            selected = null;
            animGift = gift;
            animStart = System.currentTimeMillis();
            message = "Gift sent!";
            reload();
        });
    }

    @Override public void render(Ui ui, Rect a) {
        if (!os.backend().signedIn()) {
            Rect body = AppHeader.draw(ui, a, "Gifts", null, null, null);
            AppHeader.empty(ui, body, "Sign in to send gifts", "Gifts are free cosmetic items you send to friends.");
            return;
        }
        if (selected != null) { renderSend(ui, a); return; }
        Rect body = AppHeader.draw(ui, a, "Gifts", null, nextDaily == null ? "Daily" : null, this::claimDaily);
        String[] tabs = {"Collection", "History"};
        int tw = (body.w() - 16) / 2;
        for (int i = 0; i < 2; i++) {
            Rect r = new Rect(body.x() + 8 + i * tw, body.y(), tw - 2, 14);
            int idx = i;
            if (tab == i) Gfx.round(ui.ctx, r, 7, ui.theme.accent());
            ui.centered(tabs[i], r.cx(), r.y() + 3, tab == i ? Ui.contrastOn(ui.theme.accent()) : ui.theme.muted());
            ui.onClick(r, () -> { tab = idx; scroll.toTop(); });
        }
        Rect list = new Rect(body.x(), body.y() + 18, body.w(), body.h() - 30);
        if (tab == 0) renderCollection(ui, list); else renderHistory(ui, list);
        ui.setClip(a);
        String foot = message != null ? message : nextDaily != null ? "Next daily gifts in " + nextDaily : null;
        if (foot != null) ui.muted(ui.trim(foot, body.w() - 16), body.x() + 8, body.bottom() - 10);
        renderAnimation(ui, a);
    }

    private void renderCollection(Ui ui, Rect list) {
        if (catalog.isEmpty()) { AppHeader.empty(ui, list, "Loading gifts...", null); return; }
        int cols = 3, cw = (list.w() - 16) / cols, ch = 44;
        ui.setClip(list);
        int i = 0;
        for (JsonElement e : catalog) {
            JsonObject g = e.getAsJsonObject();
            int count = owned.getOrDefault(g.get("id").getAsString(), 0);
            Rect r = new Rect(list.x() + 8 + (i % cols) * cw, list.y() + (i / cols) * (ch + 4) - scroll.offset(), cw - 4, ch);
            int color = (int) Long.parseLong(g.get("color").getAsString(), 16) | 0xFF000000;
            Gfx.round(ui.ctx, r, 7, ui.hovered(r) && count > 0 ? ui.theme.surfaceHover() : ui.theme.card());
            ui.scaledCentered(g.get("glyph").getAsString(), r.cx(), r.y() + 5, 1.8f, count > 0 ? color : Theme.alpha(color, 0x50));
            ui.centered(ui.trim(g.get("name").getAsString(), r.w() - 4), r.cx(), r.y() + 23, count > 0 ? ui.theme.text() : ui.theme.muted());
            ui.centered("x" + count, r.cx(), r.y() + 33, AccountApp.str(g, "rarity").equals("rare") ? 0xFFFFC233 : ui.theme.muted());
            if (count > 0) ui.onClick(r, () -> { selected = g; message = null; });
            i++;
        }
        scroll.measure(((catalog.size() + cols - 1) / cols) * (ch + 4), list.h());
    }

    private void renderHistory(Ui ui, Rect list) {
        if (history.isEmpty()) { AppHeader.empty(ui, list, "No gifts yet", "Gifts you send and receive appear here."); return; }
        ui.setClip(list);
        int y = list.y() - scroll.offset();
        long me = os.backend().myId();
        for (JsonElement e : history) {
            JsonObject h = e.getAsJsonObject();
            boolean sent = h.getAsJsonObject("from").get("id").getAsLong() == me;
            String other = AccountApp.str(h.getAsJsonObject(sent ? "to" : "from"), "displayName");
            String msg = AccountApp.str(h, "message");
            ui.row(new Rect(list.x() + 8, y, list.w() - 16, 28), (sent ? "To " : "From ") + other + ": " + AccountApp.str(h, "giftName"),
                    msg.isEmpty() ? null : "\"" + msg + "\"", PhoneScreen.ago(h.get("createdAt").getAsLong()), null);
            y += 31;
        }
        scroll.measure(history.size() * 31, list.h());
    }

    private void renderSend(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Send " + selected.get("name").getAsString(), () -> selected = null, null, null);
        int x = body.x() + 8, w = body.w() - 16, y = body.y();
        ui.muted("Choose a friend", x, y); y += 11;
        List<JsonElement> friends = FriendsApp.cachedFriends();
        if (friends.isEmpty()) { ui.wrapped("You need a friend to send gifts to.", x, y, w, ui.theme.text()); return; }
        for (JsonElement f : friends) {
            JsonObject u = f.getAsJsonObject().getAsJsonObject("user");
            long id = u.get("id").getAsLong();
            if (y > body.bottom() - 60) break;
            ui.toggle(new Rect(x, y, w, 16), AccountApp.str(u, "displayName"), recipient == id, () -> recipient = id);
            y += 19;
        }
        y += 4;
        ui.input(new Rect(x, y, w, 16), note); y += 20;
        ui.button(new Rect(x, y, w, 17), sending ? "Sending..." : "Send gift", true, this::send); y += 21;
        if (message != null) ui.wrapped(message, x, y, w, ui.theme.danger());
    }

    private void renderAnimation(Ui ui, Rect a) {
        if (animGift == null) return;
        float t = (System.currentTimeMillis() - animStart) / 1200f;
        if (t >= 1f || os.settings().reducedMotion && t > 0.3f) { animGift = null; return; }
        int color = (int) Long.parseLong(animGift.get("color").getAsString(), 16) | 0xFF000000;
        float scale = 1.5f + 3f * (float) Math.sin(Math.min(1f, t * 1.5f) * Math.PI / 2);
        int alpha = (int) (255 * Math.min(1f, (1f - t) * 3f));
        int y = a.cy() - 20 - Math.round(t * 30);
        ui.scaledCentered(animGift.get("glyph").getAsString(), a.cx(), y, scale, Theme.alpha(color, Math.max(4, alpha)));
        for (int i = 0; i < 8; i++) {
            double ang = i * Math.PI / 4 + t * 2;
            int r = Math.round(t * 50);
            Gfx.circle(ui.ctx, a.cx() + (int) (Math.cos(ang) * r), a.cy() - 10 + (int) (Math.sin(ang) * r), 2, Theme.alpha(color, Math.max(4, alpha)));
        }
    }

    @Override public boolean back() { if (selected != null) { selected = null; return true; } return false; }
    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
