package dev.craftphone.apps;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.app.Scroll;
import dev.craftphone.e2ee.E2ee;
import dev.craftphone.net.BackendClient;
import dev.craftphone.net.ServerChat;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Who can read a chat, each person's safety number, and what to do when it changed. */
final class EncryptionPanel {
    private final PhoneOS os = PhoneOS.get();
    private final Scroll scroll = new Scroll();
    private JsonObject chat;
    private long person = -1; // whose safety number is shown
    private String number, message;

    boolean open() { return chat != null; }
    void close() { chat = null; }
    void scroll(double amount) { scroll.scroll(amount); }

    void show(JsonObject conversation) {
        chat = conversation;
        number = message = null;
        scroll.toTop();
        List<JsonObject> others = others();
        person = others.size() == 1 ? id(others.getFirst()) : -1;
        long conv = id(chat);
        os.backend().encrypted(e -> e.prepare(conv)).whenComplete((r, e) -> loadNumber());
    }

    private static long id(JsonObject o) { return o.get("id").getAsLong(); }

    private List<JsonObject> others() {
        List<JsonObject> out = new ArrayList<>();
        java.util.Set<Long> hidden = readers(os.backend().encryption(id(chat)));
        hidden.remove(os.backend().myId());
        for (JsonElement m : chat.getAsJsonArray("members")) if (id(m.getAsJsonObject()) != os.backend().myId()) { out.add(m.getAsJsonObject()); hidden.remove(id(m.getAsJsonObject())); }
        for (long u : hidden) { // whoever has the keys is listed, also when the server doesn't name them
            JsonObject o = new JsonObject();
            o.addProperty("id", u);
            o.addProperty("displayName", "Not in the member list (" + u + ")");
            out.add(o);
        }
        return out;
    }

    /** Everybody who has the keys of the chat, and those who had them for a while. */
    private static java.util.Set<Long> readers(E2ee.Info i) {
        java.util.Set<Long> out = new java.util.TreeSet<>(i.users());
        out.addAll(i.added());
        return out;
    }

    private void loadNumber() {
        number = null;
        if (chat == null || person < 0) return;
        long conv = id(chat), who = person;
        os.backend().encrypted(e -> e.safetyNumber(conv, who)).whenComplete((n, e) -> {
            if (chat == null || id(chat) != conv || person != who) return;
            number = n;
            message = e == null ? null : BackendClient.message(e);
        });
    }

    private void act(CompletableFuture<Void> f, String done) { f.whenComplete((r, e) -> { loadNumber(); message = e == null ? done : BackendClient.message(e); }); }

    /** The line at the top of a chat: what protects new messages, in a few words. */
    static String status(E2ee.Info i, long me, JsonObject server) {
        String s = status(i, me);
        return server != null && s.startsWith("End-to-end") ? "Encrypted. " + AccountApp.str(server, "displayName") + "'s owner can read this" : s;
    }

    private static String status(E2ee.Info i, long me) {
        if (i.changed().contains(me)) return "New phone on your account - tap to check";
        if (!i.changed().isEmpty()) return "Safety number changed - tap to check";
        if (!i.added().isEmpty()) return "Someone was added - tap to check";
        if (i.problem() != null) return "Can't send yet - tap to see why";
        if (!i.active()) return "Setting up encryption...";
        return i.users().stream().allMatch(u -> u == me || i.verified().contains(u)) ? "End-to-end encrypted, verified" : "End-to-end encrypted";
    }

    void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Encryption", this::close, null, null);
        long conv = id(chat);
        E2ee.Info info = os.backend().encryption(conv);
        ui.setClip(body);
        int x = body.x() + 8, w = body.w() - 16, y = body.y() - scroll.offset(), top = y;
        String notice = os.backend().encryptionNotice();
        if (notice != null) {
            y += ui.wrapped(notice, x, y, w, ui.theme.danger()) + 3;
            ui.button(new Rect(x, y, w, 14), "OK", () -> os.backend().encrypted(E2ee::dismissNotice));
            y += 18;
        }
        y += info.problem() != null ? ui.wrapped(info.problem(), x, y, w, ui.theme.danger()) + 4
                : ServerChat.server(chat) != null ? ui.wrapped("Messages are encrypted between your phone and this Minecraft server. The server decrypts them for its players, so whoever runs it can read them. "
                        + "The player names in front of messages are what that server says. The relay in between can't read anything; it sees who writes to whom, and when.", x, y, w, ui.theme.muted()) + 4
                : ui.wrapped("New messages and calls in this chat can only be read and heard on the phones of its members, not by the server. The server still sees who writes to whom, and when. "
                        + "Messages from before this phone joined can't be read here.", x, y, w, ui.theme.muted()) + 4;
        long me = os.backend().myId();
        if (info.changed().contains(me)) { // nobody else can answer this one
            y += ui.wrapped("Another phone or computer is signed in to your own account and can read new messages here.", x, y, w, ui.theme.danger()) + 3;
            ui.button(new Rect(x, y, w / 2 - 2, 16), "That is me", () -> act(os.backend().encrypted(e -> e.accept(conv, me)), "Noted."));
            ui.button(new Rect(x + w / 2 + 2, y, w / 2 - 2, 16), "Sign it out", true, () -> act(os.backend().post("/api/v1/auth/sessions/revoke-others", null)
                    .thenCompose(r -> os.backend().encrypted(e -> e.confirmOthersGone(conv))), "Your other devices were signed out and can't read new messages in this chat."));
            y += 19;
        }
        if (!info.added().isEmpty()) {
            y += ui.wrapped("Someone was added to this chat and can read new messages. Check the list below. If you don't know somebody in it, or it says \"Not in the member list\", don't write here.", x, y, w, ui.theme.danger()) + 3;
            ui.button(new Rect(x, y, w, 16), "I know everyone here", () -> act(os.backend().encrypted(e -> e.acceptPeople(conv, readers(info))), "Noted."));
            y += 19;
        }
        for (JsonObject u : others()) {
            long who = id(u);
            ui.row(new Rect(x, y, w, 28), AccountApp.str(u, "displayName"), standing(info, who), null, () -> { person = who; message = null; loadNumber(); });
            y += 31;
            if (who == person) y = person(ui, x, y, w, conv, u, info);
        }
        if (message != null) y += ui.wrapped(message, x, y, w, ui.theme.accent()) + 4;
        scroll.measure(y - top + 8, body.h());
        ui.setClip(a);
    }

    private static String standing(E2ee.Info i, long who) {
        if (i.changed().contains(who)) return i.verified().contains(who) ? "Changed since you verified it!" : "Safety number changed";
        if (i.added().contains(who)) return i.users().contains(who) ? "Can read along: check who it is" : "Could read along for a while";
        if (!i.users().contains(who)) return "No encryption keys yet: can't read along";
        return i.verified().contains(who) ? "Verified" : "Not compared yet";
    }

    private int person(Ui ui, int x, int y, int w, long conv, JsonObject u, E2ee.Info info) {
        if (number == null) return y;
        long who = id(u);
        String shown = number, name = AccountApp.str(u, "displayName");
        String[] g = shown.split(" ");
        for (int row = 0; row < 4; row++) { ui.centered(g[row * 3] + "  " + g[row * 3 + 1] + "  " + g[row * 3 + 2], x + w / 2, y, ui.theme.text()); y += 11; }
        y += 2;
        boolean changed = info.changed().contains(who);
        y += ui.wrapped(changed ? name + " has a new phone or signed in again - or someone is trying to listen in. Compare the number again to be sure."
                : "Compare this number with " + name + ", face to face or in another way you trust. If both phones show the same one, nobody is in between.", x, y, w, changed ? ui.theme.danger() : ui.theme.muted()) + 3;
        if (changed || !info.verified().contains(who)) {
            ui.button(new Rect(x, y, w, 16), "The numbers match", true, () -> act(os.backend().encrypted(e -> e.verify(conv, who, shown)), "Marked as verified."));
            y += 19;
        }
        if (changed || info.verified().contains(who)) {
            ui.button(new Rect(x, y, w, 16), changed ? "Continue without comparing" : "Remove verification", () -> act(os.backend().encrypted(e -> e.accept(conv, who)), "Not verified any more."));
            y += 19;
        }
        return y;
    }
}
