package dev.craftphone.apps.games;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.apps.AppHeader;
import dev.craftphone.apps.FriendsApp;
import dev.craftphone.net.BackendClient;
import dev.craftphone.net.ServerChat;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyInput;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The games on the phone: chess and tic-tac-toe against the computer or a friend, and 2048. */
public final class GamesApp extends PhoneApp {
    private static final int MAX_FINISHED = 3;
    private static long viewing = -1; // the friend's game on the screen, which needs no notification

    private final JsonStore<GamesData> store = os.store("games", GamesData.class, GamesData::new);
    private final Scroll scroll = new Scroll(), friendScroll = new Scroll();
    private final Consumer<JsonObject> events = this::onEvent;
    private List<OnlineGame> online = List.of();
    private MatchScreen match;
    private Screen2048 tiles;
    private String inviting, error;

    public static boolean isViewing(long id) { return viewing == id && MinecraftClient.getInstance().currentScreen instanceof PhoneScreen && "games".equals(PhoneOS.get().currentId()); }

    /** For tests. */
    public dev.craftphone.games.BoardGame board() { return match == null ? null : match.game(); }
    /** Whether the board on the screen is a running game with a friend whose moves the server all has. */
    public boolean friendsGameRuns() { return match != null && match.online() != null && match.online().active() && match.online().moves().size() == match.game().moves().size(); }
    /** Whether this player makes the first move in the friend's game on the screen (the server draws lots). */
    public boolean friendsGameFirst() { return match != null && match.online() != null && match.online().first(); }
    public int score2048() { return tiles == null ? -1 : tiles.game().score(); }

    @Override public void onOpen() {
        os.backend().addListener(events);
        load();
    }

    @Override public void onClose() { os.backend().removeListener(events); viewing = -1; }

    @Override public void openTarget(String target) {
        if (target == null) return;
        os.backend().get("/api/v1/games/" + target).whenComplete((r, e) -> { if (e == null) open(OnlineGame.of(r.getAsJsonObject(), os.backend().myId())); else error = BackendClient.message(e); });
    }

    private void onEvent(JsonObject ev) {
        switch (ev.get("type").getAsString()) {
            case "ready" -> { load(); if (match != null && match.online() != null) match.reload(); }
            case "game.invited", "game.updated" -> {
                OnlineGame g = OnlineGame.of(ev.getAsJsonObject("data"), os.backend().myId());
                if (match != null && match.online() != null && match.online().id() == g.id()) match.show(g);
                load();
            }
            default -> { }
        }
    }

    private void load() {
        if (!os.backend().signedIn()) return;
        FriendsApp.loadFriends(null);
        os.backend().get("/api/v1/games").whenComplete((r, e) -> {
            if (e != null) return; // the banner says that it is offline
            List<OnlineGame> all = new ArrayList<>();
            int finished = 0;
            for (JsonElement g : r.getAsJsonArray()) {
                OnlineGame o = OnlineGame.of(g.getAsJsonObject(), os.backend().myId());
                if (!o.finished() || finished++ < MAX_FINISHED) all.add(o);
            }
            online = all;
        });
    }

    private void open(OnlineGame g) { inviting = null; tiles = null; match = new MatchScreen(g); }
    private void openSolo(String type) { match = new MatchScreen(type, store.get().solo(type), store::save); }

    private void answer(OnlineGame g, String action) {
        os.backend().post("/api/v1/games/" + g.id() + "/" + action, null).whenComplete((r, e) -> {
            error = e == null ? null : BackendClient.message(e);
            if (e == null && action.equals("accept")) open(OnlineGame.of(r.getAsJsonObject(), os.backend().myId()));
            load();
        });
    }

    private void invite(long friend) {
        JsonObject b = new JsonObject();
        b.addProperty("type", inviting);
        b.addProperty("opponentId", friend);
        os.backend().post("/api/v1/games", b).whenComplete((r, e) -> {
            error = e == null ? null : BackendClient.message(e);
            if (e == null) { open(OnlineGame.of(r.getAsJsonObject(), os.backend().myId())); load(); }
        });
    }

    // ---- input ----

    @Override public boolean back() {
        if (match == null && tiles == null && inviting == null) return false;
        match = null;
        tiles = null;
        inviting = null;
        error = null;
        load();
        return true;
    }

    @Override public boolean keyPressed(KeyInput in) { return tiles != null && tiles.keyPressed(in.key()); }

    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (match != null || tiles != null) return false;
        (inviting == null ? scroll : friendScroll).scroll(amount);
        return true;
    }

    // ---- drawing ----

    @Override public void render(Ui ui, Rect a) {
        if (!os.backend().signedIn()) {
            online = List.of();
            inviting = null;
            if (match != null && match.online() != null) match = null;
        }
        viewing = match == null || match.online() == null ? -1 : match.online().id();
        if (match != null) match.render(ui, a, this::back);
        else if (tiles != null) tiles.render(ui, a, this::back);
        else if (inviting != null) renderFriends(ui, a);
        else renderHub(ui, a);
    }

    private void renderHub(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Games", null, null, null);
        int banner = AppHeader.offline(ui, body);
        body = new Rect(body.x(), body.y() + banner, body.w(), body.h() - banner);
        ui.scrollClip(body, scroll);
        int scrolled = scroll.offset(), y = body.y() - scrolled;
        if (error != null) y += ui.wrapped(error, body.x() + 8, y, body.w() - 16, ui.theme.danger()) + 3;
        GamesData d = store.get();
        y = card(ui, body, y, "chess", record(d.chess));
        y = card(ui, body, y, "tictactoe", record(d.tictactoe));
        y = card(ui, body, y, "2048", d.best2048 == 0 ? "Join the tiles" : "Best: " + d.best2048);
        if (!online.isEmpty()) {
            ui.muted("With friends", body.x() + 10, y + 3);
            y += 15;
            for (OnlineGame g : online) y = onlineRow(ui, body, y, g);
        }
        scroll.measure(y + scrolled - body.y(), body.h());
        ui.setClip(a);
    }

    private static String record(GamesData.Solo s) {
        if (s.running) return "Tap to go on";
        return s.won + s.lost + s.drawn == 0 ? "Computer or friend" : s.won + " won, " + s.lost + " lost, " + s.drawn + " drawn";
    }

    private int card(Ui ui, Rect body, int y, String type, String text) {
        boolean board = !type.equals("2048");
        Rect r = new Rect(body.x() + 8, y, body.w() - 16, board ? 56 : 38), icon = new Rect(r.x() + 5, r.y() + 5, 28, 28);
        int back = ui.lit(r);
        Gfx.round(ui.ctx, r, 8, back);
        if (board) {
            Gfx.sprite(ui.ctx, type.equals("chess") ? 3 : 2, 2, icon.x(), icon.y(), 28, 0xFFFFFFFF);
            Gfx.sprite(ui.ctx, type.equals("chess") ? 4 : 0, type.equals("chess") ? 0 : 2, icon.x() + 2, icon.y() + 2, 24, 0xFFFFFFFF);
            Gfx.roundOff(ui.ctx, icon, 7, back);
        } else {
            Gfx.round(ui.ctx, icon, 7, 0xFFF9D849);
            ui.fit("2048", icon, 0xFF3A2A00);
        }
        int room = r.w() - 46;
        ui.fit(board ? OnlineGame.name(type) : "2048", icon.right() + 7, r.y() + 9, room, ui.theme.text());
        ui.fit(text, icon.right() + 7, r.y() + 21, room, ui.theme.muted());
        ui.mark("game:" + type, r);
        ui.onClick(r, () -> { error = null; if (board) openSolo(type); else tiles = new Screen2048(store.get(), store::save); });
        if (!board) return r.bottom() + 4;
        Rect invite = new Rect(r.x() + 5, r.y() + 37, r.w() - 10, 15);
        ui.mark("invite:" + type, invite);
        ui.button(invite, "Invite a friend", true, () -> {
            error = os.backend().signedIn() ? null : "Sign in in the Account app to play with friends.";
            if (error == null) { inviting = type; FriendsApp.loadFriends(null); }
        });
        return r.bottom() + 4;
    }

    private int onlineRow(Ui ui, Rect body, int y, OnlineGame g) {
        Rect r = new Rect(body.x() + 8, y, body.w() - 16, 28);
        ui.row(r, OnlineGame.name(g.type()) + " - " + g.other(), g.state(), null, () -> open(g));
        ui.mark("online:" + g.id(), r);
        if (g.myTurn()) Gfx.circle(ui.ctx, r.right() - 9, r.y() + 9, 3, ui.theme.accent());
        if (!g.invited() || !g.invitedMe()) return y + 31;
        int half = (r.w() - 4) / 2;
        ui.button(new Rect(r.x(), r.bottom() + 2, half, 14), "Accept", true, () -> answer(g, "accept"));
        ui.button(new Rect(r.right() - half, r.bottom() + 2, half, 14), "Decline", () -> answer(g, "decline"));
        return y + 48;
    }

    private void renderFriends(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Play with", this::back, null, null);
        List<JsonElement> friends = FriendsApp.cachedFriends().stream().filter(f -> !ServerChat.isServer(f.getAsJsonObject().getAsJsonObject("user"))).toList();
        if (friends.isEmpty()) { AppHeader.empty(ui, body, "No friends yet", "Add friends in the Friends app first."); return; }
        if (error != null) { ui.fit(error, new Rect(body.x() + 8, body.y(), body.w() - 16, 9), ui.theme.danger()); body = new Rect(body.x(), body.y() + 12, body.w(), body.h() - 12); }
        ui.scrollClip(body, friendScroll);
        int y = body.y() - friendScroll.offset();
        for (JsonElement f : friends) {
            JsonObject u = f.getAsJsonObject().getAsJsonObject("user");
            Rect r = new Rect(body.x() + 8, y, body.w() - 16, 18);
            ui.row(r, u.get("displayName").getAsString(), null, "@" + u.get("username").getAsString(), () -> invite(u.get("id").getAsLong()));
            ui.mark("play:" + u.get("id").getAsLong(), r);
            y += 21;
        }
        friendScroll.measure(friends.size() * 21, body.h());
        ui.setClip(a);
    }
}
