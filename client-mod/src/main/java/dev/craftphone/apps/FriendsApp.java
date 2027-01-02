package dev.craftphone.apps;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.net.BackendClient;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Friends list with presence, requests, user search, and a profile sheet with message/gift/remove/block. */
public final class FriendsApp extends PhoneApp {
    private static final List<JsonElement> CACHE = new ArrayList<>();

    /** Last loaded friend list, for search and pickers. Empty when signed out. */
    public static List<JsonElement> cachedFriends() { return dev.craftphone.os.PhoneOS.get().backend().signedIn() ? List.copyOf(CACHE) : List.of(); }

    private static final long FRESH_MS = 30_000;
    private static long asked;

    /** How many friends are online, for the home screen. Asks the server again only when the list is older than {@link #FRESH_MS}. */
    public static int online() {
        if (System.currentTimeMillis() - asked > FRESH_MS) { asked = System.currentTimeMillis(); loadFriends(null); }
        return (int) cachedFriends().stream().map(f -> f.getAsJsonObject().getAsJsonObject("user"))
                .filter(u -> !dev.craftphone.net.ServerChat.isServer(u) && !PresenceText.status(u).equals("Offline")).count();
    }

    public static void forget() { CACHE.clear(); asked = 0; }

    private final Scroll scroll = new Scroll();
    private final TextInput query = new TextInput(40, false).placeholder("Search by username").onSubmit(this::search);
    private final Consumer<JsonObject> listener = this::onEvent;
    private int tab;
    private JsonArray incoming = new JsonArray(), outgoing = new JsonArray(), results = new JsonArray(), blocked = new JsonArray();
    private final ProfileSheet profile = new ProfileSheet();
    private String message;
    private boolean loading;

    @Override public void onOpen() {
        os.backend().addListener(listener);
        reload();
    }

    @Override public void onClose() { os.backend().removeListener(listener); }

    private void onEvent(JsonObject ev) {
        String t = ev.get("type").getAsString();
        if (t.startsWith("friend.") || t.equals("presence")) { reload(); if (profile.open()) profile.refresh(); }
    }

    public static void loadFriends(Runnable after) {
        dev.craftphone.os.PhoneOS.get().backend().get("/api/v1/friends").whenComplete((r, e) -> {
            if (e == null) { CACHE.clear(); r.getAsJsonArray().forEach(CACHE::add); }
            if (after != null) after.run();
        });
    }

    private void reload() {
        if (!os.backend().signedIn()) return;
        loading = true;
        loadFriends(() -> loading = false);
        os.backend().get("/api/v1/friends/requests").whenComplete((r, e) -> {
            if (e != null) { message = BackendClient.message(e); return; }
            incoming = r.getAsJsonObject().getAsJsonArray("incoming");
            outgoing = r.getAsJsonObject().getAsJsonArray("outgoing");
        });
        os.backend().get("/api/v1/blocks").whenComplete((r, e) -> { if (e == null) blocked = r.getAsJsonArray(); });
    }

    private void search(String q) {
        if (q.isBlank()) return;
        os.backend().get("/api/v1/users/search?q=" + dev.craftphone.integrations.ExternalLinks.encode(q.strip())).whenComplete((r, e) -> {
            if (e != null) message = BackendClient.message(e);
            else { results = r.getAsJsonArray(); message = results.isEmpty() ? "No users found." : null; }
        });
    }

    private void act(java.util.concurrent.CompletableFuture<JsonElement> f, String ok) {
        f.whenComplete((r, e) -> { message = e != null ? BackendClient.message(e) : ok; reload(); });
    }

    private void sendRequest(long userId) {
        JsonObject b = new JsonObject();
        b.addProperty("userId", userId);
        act(os.backend().post("/api/v1/friends/requests", b), "Request sent.");
    }

    @Override public void render(Ui ui, Rect a) {
        if (!os.backend().signedIn()) {
            Rect body = AppHeader.draw(ui, a, "Friends", null, null, null);
            AppHeader.signIn(ui, body, "Sign in to add friends", "Open the Account app to sign in or create an account.");
            return;
        }
        if (profile.open()) { profile.render(ui, a); return; }
        Rect body = AppHeader.draw(ui, a, "Friends", null, null, null);
        String[] tabs = {"Friends", "Requests" + (incoming.isEmpty() ? "" : " (" + incoming.size() + ")"), "Find"};
        ui.tabs("friends", new Rect(body.x() + 8, body.y(), body.w() - 16, 14), tabs, tab, i -> { tab = i; scroll.toTop(); message = null; });
        Rect list = new Rect(body.x(), body.y() + 18, body.w(), body.h() - 30);
        if (message != null) ui.fit(message, body.x() + 8, body.bottom() - 10, body.w() - 16, ui.theme.muted());
        switch (tab) {
            case 0 -> renderFriends(ui, list);
            case 1 -> renderRequests(ui, list);
            default -> renderFind(ui, list);
        }
        ui.setClip(a);
    }

    private void renderFriends(Ui ui, Rect list) {
        if (CACHE.isEmpty()) { AppHeader.empty(ui, list, loading ? "Loading..." : "No friends yet", loading ? null : "Use Find to search for players."); return; }
        List<JsonElement> sorted = new ArrayList<>(CACHE);
        sorted.sort((x, y) -> Boolean.compare(online(y), online(x)));
        ui.scrollClip(list, scroll);
        int y = list.y() - scroll.offset();
        for (JsonElement f : sorted) {
            JsonObject u = f.getAsJsonObject().getAsJsonObject("user");
            Rect r = new Rect(list.x() + 8, y, list.w() - 16, 26);
            ui.row(r, "    " + AccountApp.str(u, "displayName"), "    " + presence(u), null, () -> profile.show(u));
            Gfx.circle(ui.ctx, r.x() + 9, r.cy(), 3, online(f) ? ui.theme.success() : ui.theme.muted());
            y += 29;
        }
        scroll.measure(sorted.size() * 29, list.h());
    }

    private static boolean online(JsonElement f) {
        JsonObject u = f.isJsonObject() && f.getAsJsonObject().has("user") ? f.getAsJsonObject().getAsJsonObject("user") : f.getAsJsonObject();
        return u.has("online") && u.get("online").getAsBoolean();
    }

    private static String presence(JsonObject u) {
        String msg = AccountApp.str(u, "statusMessage");
        String s = PresenceText.brief(u);
        return msg.isEmpty() || s.startsWith("Offline") ? s : s + " - " + msg;
    }

    private void renderRequests(Ui ui, Rect list) {
        ui.scrollClip(list, scroll);
        int y = list.y() - scroll.offset();
        if (incoming.isEmpty() && outgoing.isEmpty()) { AppHeader.empty(ui, list, "No pending requests", null); return; }
        for (JsonElement e : incoming) {
            JsonObject req = e.getAsJsonObject(), u = req.getAsJsonObject("from");
            long id = req.get("id").getAsLong();
            Rect r = new Rect(list.x() + 8, y, list.w() - 16, 34);
            Gfx.round(ui.ctx, r, 8, ui.theme.card());
            ui.fit(AccountApp.str(u, "displayName") + " @" + AccountApp.str(u, "username"), r.x() + 6, r.y() + 4, r.w() - 10, ui.theme.text());
            int bw = (r.w() - 16) / 2;
            ui.button(new Rect(r.x() + 5, r.y() + 16, bw, 13), "Accept", true, () -> act(os.backend().post("/api/v1/friends/requests/" + id + "/accept", null), "Friend added."));
            ui.button(new Rect(r.x() + 11 + bw, r.y() + 16, bw, 13), "Decline", () -> act(os.backend().post("/api/v1/friends/requests/" + id + "/reject", null), "Declined."));
            y += 37;
        }
        for (JsonElement e : outgoing) {
            JsonObject req = e.getAsJsonObject(), u = req.getAsJsonObject("to");
            long id = req.get("id").getAsLong();
            Rect r = new Rect(list.x() + 8, y, list.w() - 16, 26);
            ui.row(r, AccountApp.str(u, "displayName"), "Waiting for reply", null, null);
            ui.button(new Rect(r.right() - 44, r.y() + 6, 40, 13), "Cancel", () -> act(os.backend().delete("/api/v1/friends/requests/" + id), "Cancelled."));
            y += 29;
        }
        scroll.measure(incoming.size() * 37 + outgoing.size() * 29, list.h());
    }

    private void renderFind(Ui ui, Rect list) {
        ui.input(new Rect(list.x() + 8, list.y(), list.w() - 16, 16), query);
        Rect rl = new Rect(list.x(), list.y() + 20, list.w(), list.h() - 20);
        ui.scrollClip(rl, scroll);
        int y = rl.y() - scroll.offset();
        for (JsonElement e : results) {
            JsonObject u = e.getAsJsonObject();
            String rel = AccountApp.str(u, "relationship");
            Rect r = new Rect(rl.x() + 8, y, rl.w() - 16, 26);
            ui.row(r, AccountApp.str(u, "displayName"), "@" + AccountApp.str(u, "username"), null, () -> profile.show(u));
            if (rel.equals("none")) ui.button(new Rect(r.right() - 34, r.y() + 6, 30, 13), "Add", true, () -> sendRequest(u.get("id").getAsLong()));
            else ui.right(rel.equals("friend") ? "Friend" : rel.equals("self") ? "You" : rel.equals("blocked") ? "Blocked" : "Pending", r.right() - 6, r.y() + 9, ui.theme.muted());
            y += 29;
        }
        scroll.measure(results.size() * 29, rl.h());
    }

    @Override public void openTarget(String target) {
        for (JsonElement f : CACHE) {
            JsonObject u = f.getAsJsonObject().getAsJsonObject("user");
            if (u.get("id").getAsString().equals(target)) profile.show(u);
        }
    }

    @Override public boolean back() { if (profile.open()) { profile.close(); return true; } return false; }
    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (profile.open()) profile.scroll(amount); else scroll.scroll(amount);
        return true;
    }
}
