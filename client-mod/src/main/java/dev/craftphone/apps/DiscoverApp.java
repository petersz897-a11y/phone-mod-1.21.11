package dev.craftphone.apps;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.integrations.ExternalLinks;
import dev.craftphone.net.BackendClient;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

import java.util.function.Consumer;

/**
 * Find other CraftPhone players through the CraftPhone server, whatever Minecraft server anyone is on:
 * search (username, display name, verified Minecraft name), suggestions, who is online / in Minecraft / on the
 * phone, and players you really met in game. Every list honours the other players' privacy settings.
 */
public final class DiscoverApp extends PhoneApp {
    private static final String[] TABS = {"Find", "Suggested", "Online", "Met"};
    private static final String[][] FILTERS = {{"all", "All"}, {"online", "Online"}, {"minecraft", "In game"}, {"craftphone", "On phone"}};

    private final Scroll scroll = new Scroll();
    private final TextInput query = new TextInput(32, false).placeholder("Name or Minecraft name").onSubmit(q -> load());
    private final ProfileSheet profile = new ProfileSheet();
    private final Consumer<JsonObject> listener = this::onEvent;
    private int tab;
    private String filter = "all";
    private JsonArray results = new JsonArray();
    private String message;
    private boolean loading;

    @Override public void onOpen() {
        os.backend().addListener(listener);
        load();
    }

    @Override public void onClose() { os.backend().removeListener(listener); }

    @Override public void openTarget(String target) {
        if (target != null && target.startsWith("user:")) {
            JsonObject u = new JsonObject();
            u.addProperty("id", Long.parseLong(target.substring(5)));
            profile.show(u);
        }
    }

    private void onEvent(JsonObject ev) {
        String t = ev.get("type").getAsString();
        if (t.startsWith("friend.")) { load(); if (profile.open()) profile.refresh(); }
        else if (t.equals("presence") && tab == 2) load();
    }

    private void load() {
        if (!os.backend().signedIn()) return;
        String path = switch (tab) {
            case 0 -> query.get().isBlank() ? null
                    : "/api/v1/discover/search?q=" + ExternalLinks.encode(query.get().strip()) + "&filter=" + filter;
            case 1 -> "/api/v1/discover/suggested";
            case 2 -> "/api/v1/discover/online?filter=" + (filter.equals("all") ? "online" : filter);
            default -> "/api/v1/discover/encounters";
        };
        if (path == null) { results = new JsonArray(); message = null; return; }
        loading = true;
        os.backend().get(path).whenComplete((r, e) -> {
            loading = false;
            if (e != null) { message = BackendClient.message(e); return; }
            results = r.getAsJsonArray();
            message = results.isEmpty() ? empty() : null;
        });
    }

    private String empty() {
        return switch (tab) {
            case 0 -> "Nobody found. People can hide from search in their privacy settings.";
            case 1 -> "No suggestions yet. Add a friend first, or play with other CraftPhone users.";
            case 2 -> "Nobody you can see is online right now.";
            default -> "Players you play with (both with a linked Minecraft account) appear here.";
        };
    }

    @Override public void render(Ui ui, Rect a) {
        if (!os.backend().signedIn()) {
            Rect body = AppHeader.draw(ui, a, "Discover", null, null, null);
            AppHeader.empty(ui, body, "Sign in to find players", "CraftPhone friends work across every Minecraft server.");
            ui.button(new Rect(body.x() + 20, body.bottom() - 30, body.w() - 40, 16), "Open Account", true, () -> os.open("profile"));
            return;
        }
        if (profile.open()) { profile.render(ui, a); return; }
        Rect body = AppHeader.draw(ui, a, "Discover", null, "\u2699", () -> os.open("settings", "privacy"));
        boolean narrow = body.w() < 150; // small windows: tabs and filters in two rows of two
        int cols = narrow ? 2 : 4, tw = (body.w() - 16) / cols;
        for (int i = 0; i < TABS.length; i++) {
            Rect r = new Rect(body.x() + 8 + (i % cols) * tw, body.y() + (i / cols) * 16, tw - 2, 14);
            int idx = i;
            if (tab == i) Gfx.round(ui.ctx, r, 7, ui.theme.accent());
            fit(ui, TABS[i], r, tab == i ? Ui.contrastOn(ui.theme.accent()) : ui.theme.muted());
            ui.onClick(r, () -> { tab = idx; scroll.toTop(); results = new JsonArray(); message = null; load(); });
        }
        int y = body.y() + (narrow ? 34 : 18);
        if (tab == 0) { ui.input(new Rect(body.x() + 8, y, body.w() - 16, 16), query); y += 20; }
        if (tab == 0 || tab == 2) {
            int fw = (body.w() - 16) / cols;
            for (int i = 0; i < FILTERS.length; i++) {
                if (tab == 2 && i == 0) continue; // "online" list is always online
                String f = FILTERS[i][0];
                Rect fr = new Rect(body.x() + 8 + (i % cols) * fw, y + (i / cols) * 15, fw - 2, 13);
                ui.button(fr, "", filter.equals(f), () -> { filter = f; load(); });
                fit(ui, FILTERS[i][1], fr, filter.equals(f) ? Ui.contrastOn(ui.theme.accent()) : ui.theme.text());
            }
            y += narrow ? 32 : 17;
        }
        Rect list = new Rect(body.x(), y, body.w(), body.bottom() - y);
        if (results.isEmpty()) {
            String hint = loading ? "Loading..." : message != null ? message : tab == 0 ? "Search for a CraftPhone username, display name or Minecraft name." : null;
            if (hint != null) ui.wrapped(hint, list.x() + 10, list.y() + 6, list.w() - 20, ui.theme.muted());
            return;
        }
        ui.setClip(list);
        int ry = list.y() - scroll.offset();
        for (JsonElement e : results) {
            JsonObject u = e.getAsJsonObject();
            Rect r = new Rect(list.x() + 8, ry, list.w() - 16, 26);
            int room = r.w() - (r.w() >= 130 ? 62 : 30);
            ui.row(r, "      " + ui.trim(AccountApp.str(u, "displayName"), room), "      " + ui.trim(subtitle(u), r.w() - 30), null, () -> profile.show(u));
            ProfileSheet.avatar(ui, u, r.x() + 4, r.y() + 5, 16);
            if (r.w() >= 130) action(ui, r, u); // narrow rows: tap the row, the profile has the buttons
            ry += 29;
        }
        scroll.measure(results.size() * 29, list.h());
        ui.setClip(a);
    }

    /** Centred label in r, shrunk to 3/4 size when it doesn't fit (narrow phones). */
    private static void fit(Ui ui, String label, Rect r, int color) {
        int w = net.minecraft.client.MinecraftClient.getInstance().textRenderer.getWidth(label);
        if (w <= r.w() - 4) ui.centered(label, r.cx(), r.y() + (r.h() - 8) / 2, color);
        else ui.scaledCentered(ui.trim(label, (int) ((r.w() - 2) / 0.75f)), r.cx(), r.y() + (r.h() - 6) / 2, 0.75f, color);
    }

    private String subtitle(JsonObject u) {
        String sub = "@" + AccountApp.str(u, "username");
        if (tab == 1) {
            String reason = AccountApp.str(u, "reason");
            long mutual = u.has("mutualFriends") ? u.get("mutualFriends").getAsLong() : 0;
            sub = reason.equals("mutual") ? mutual + " mutual" : reason.equals("met") ? "Met in Minecraft" : "New on CraftPhone";
        } else if (tab == 3 && u.has("lastSeen")) {
            sub = "Met " + dev.craftphone.ui.PhoneScreen.ago(u.get("lastSeen").getAsLong());
        } else {
            sub += " - " + PresenceText.brief(u);
        }
        return sub;
    }

    private void action(Ui ui, Rect r, JsonObject u) {
        String rel = AccountApp.str(u, "relationship");
        long id = u.get("id").getAsLong();
        switch (rel) {
            case "none" -> {
                JsonObject req = new JsonObject();
                req.addProperty("userId", id);
                ui.button(new Rect(r.right() - 34, r.y() + 6, 30, 13), "Add", true, () -> os.backend().post("/api/v1/friends/requests", req)
                        .whenComplete((x, err) -> { message = err != null ? BackendClient.message(err) : null; u.addProperty("relationship", "requested"); }));
            }
            case "requested" -> ui.right("Sent", r.right() - 6, r.y() + 9, ui.theme.muted());
            case "incoming" -> ui.right("Wants to add you", r.right() - 6, r.y() + 9, ui.theme.accent());
            case "friend" -> ui.right("Friend", r.right() - 6, r.y() + 9, ui.theme.success());
            default -> { }
        }
    }

    /** Search as if typed into the search box (also used by the two-client test). */
    public void search(String q) { tab = 0; filter = "all"; query.set(q); load(); }

    public boolean shows(long userId) {
        for (JsonElement e : results) if (e.getAsJsonObject().get("id").getAsLong() == userId) return true;
        return false;
    }

    @Override public boolean back() { if (profile.open()) { profile.close(); return true; } return false; }
    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (profile.open()) profile.scroll(amount); else scroll.scroll(amount);
        return true;
    }
}
