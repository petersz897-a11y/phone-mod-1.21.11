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
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Direct and group chats. Messages carry a client id so a retried send is stored once; live events are
 * de-duplicated by message id and gaps in the per-conversation sequence are filled from the server.
 */
public final class MessagesApp extends PhoneApp {
    private static String viewing; // conversation open on screen, for notification suppression

    public static boolean isViewing(String conversationId) {
        return conversationId.equals(viewing) && MinecraftClient.getInstance().currentScreen instanceof PhoneScreen
                && "messages".equals(dev.craftphone.os.PhoneOS.get().currentId());
    }

    /** One message in the open chat. pending/failed are local states for messages not yet confirmed. */
    private static final class Msg {
        JsonObject data;
        String clientId;
        boolean pending, failed;
        long seq() { return data.has("seq") ? data.get("seq").getAsLong() : Long.MAX_VALUE; }
    }

    private final Scroll listScroll = new Scroll(), chatScroll = new Scroll();
    private final TextInput compose = new TextInput(2000, false).placeholder("Message").onSubmit(s -> send());
    private final TextInput groupName = new TextInput(40, false).placeholder("Group name");
    private final Consumer<JsonObject> listener = this::onEvent;
    private JsonArray conversations = new JsonArray();
    private JsonObject open; // open conversation
    private final List<Msg> messages = new ArrayList<>();
    private final Set<Long> seenIds = new HashSet<>();
    private final Map<Long, Long> typing = new HashMap<>(); // userId -> until
    private final Set<Long> groupPick = new HashSet<>();
    private JsonObject replyTo, editing, menu;
    private boolean picking, creatingGroup, loadingList;
    private long lastTypingSent;
    private String error;
    private String pendingTarget;
    private boolean focusCompose;
    private final EncryptionPanel encryption = new EncryptionPanel();

    @Override public void onOpen() {
        os.backend().addListener(listener);
        if (os.backend().signedIn()) { loadList(); FriendsApp.loadFriends(null); }
    }

    @Override public void onClose() { os.backend().removeListener(listener); viewing = null; }

    @Override public void openTarget(String target) {
        if (target.startsWith("user:")) startDirect(Long.parseLong(target.substring(5)));
        else pendingTarget = target;
        tryOpenPending();
    }

    private void tryOpenPending() {
        if (pendingTarget == null) return;
        for (JsonElement c : conversations) if (c.getAsJsonObject().get("id").getAsString().equals(pendingTarget)) { openChat(c.getAsJsonObject()); pendingTarget = null; return; }
    }

    private void loadList() {
        loadingList = true;
        os.backend().get("/api/v1/conversations").whenComplete((r, e) -> {
            loadingList = false;
            if (e != null) { error = BackendClient.message(e); return; }
            conversations = r.getAsJsonArray();
            error = null;
            tryOpenPending();
        });
    }

    private void startDirect(long userId) {
        JsonObject b = new JsonObject();
        b.addProperty("userId", userId);
        os.backend().post("/api/v1/conversations/direct", b).whenComplete((r, e) -> {
            if (e != null) { error = BackendClient.message(e); return; }
            picking = false;
            openChat(r.getAsJsonObject());
            loadList();
        });
    }

    private void createGroup() {
        if (groupName.get().isBlank() || groupPick.isEmpty()) { error = "Name the group and pick at least one friend."; return; }
        JsonObject b = new JsonObject();
        b.addProperty("name", groupName.get().strip());
        JsonArray ids = new JsonArray();
        groupPick.forEach(ids::add);
        b.add("memberIds", ids);
        os.backend().post("/api/v1/conversations/group", b).whenComplete((r, e) -> {
            if (e != null) { error = BackendClient.message(e); return; }
            picking = creatingGroup = false;
            groupPick.clear();
            groupName.clear();
            openChat(r.getAsJsonObject());
            loadList();
        });
    }

    private void openChat(JsonObject c) {
        open = c;
        viewing = c.get("id").getAsString();
        long id = c.get("id").getAsLong();
        os.backend().encrypted(e -> e.prepare(id)); // the status line under the title shows how it went
        messages.clear();
        seenIds.clear();
        replyTo = editing = menu = null;
        error = null;
        focusCompose = true;
        encryption.close();
        os.notifications().markAppRead("messages");
        os.backend().get("/api/v1/conversations/" + viewing + "/messages?limit=60").whenComplete((r, e) -> {
            if (e != null) { error = BackendClient.message(e); return; }
            for (JsonElement m : r.getAsJsonArray()) add(m.getAsJsonObject(), null);
            chatScroll.toBottom();
            markRead();
        });
    }

    private long lastSeq() {
        long s = 0;
        for (Msg m : messages) if (!m.pending && !m.failed) s = Math.max(s, m.seq());
        return s;
    }

    /** Adds or replaces a confirmed message; ignores duplicates. Keeps sequence order. */
    private void add(JsonObject m, String clientId) {
        long id = m.get("id").getAsLong();
        String cid = clientId != null ? clientId : AccountApp.str(m, "clientId");
        for (Msg x : messages) {
            if ((x.clientId != null && x.clientId.equals(cid)) && (x.pending || x.failed)) { x.data = m; x.pending = x.failed = false; seenIds.add(id); sort(); return; }
            if (!x.pending && !x.failed && x.data.get("id").getAsLong() == id) { x.data = m; return; } // edit/delete update
        }
        if (!seenIds.add(id)) return;
        Msg n = new Msg();
        n.data = m;
        n.clientId = cid;
        messages.add(n);
        sort();
    }

    private void sort() { messages.sort((a, b) -> Long.compare(a.seq(), b.seq())); }

    private void fillGap() {
        if (open == null) return;
        os.backend().get("/api/v1/conversations/" + viewing + "/messages?after=" + lastSeq() + "&limit=100").whenComplete((r, e) -> {
            if (e == null) for (JsonElement m : r.getAsJsonArray()) add(m.getAsJsonObject(), null);
        });
    }

    private void onEvent(JsonObject ev) {
        String type = ev.get("type").getAsString();
        JsonObject d = ev.has("data") && ev.get("data").isJsonObject() ? ev.getAsJsonObject("data") : null;
        switch (type) {
            case "ready" -> { if (open != null) fillGap(); loadList(); }
            case "message.new", "message.updated" -> {
                if (open != null && d.get("conversationId").getAsString().equals(viewing)) {
                    boolean bottom = chatScroll.atBottom();
                    long seq = d.get("seq").getAsLong();
                    if (type.equals("message.new") && seq > lastSeq() + 1 && lastSeq() > 0) fillGap();
                    add(d, null);
                    if (d.getAsJsonObject("sender").get("id").getAsLong() != os.backend().myId()) typing.remove(d.getAsJsonObject("sender").get("id").getAsLong());
                    if (bottom) chatScroll.toBottom();
                    if (isViewing(viewing)) markRead();
                }
                if (open == null) loadList();
            }
            case "typing" -> { if (d != null && d.get("conversationId").getAsString().equals(viewing)) typing.put(d.get("userId").getAsLong(), System.currentTimeMillis() + 4000); }
            case "receipt.delivered" -> {
                if (open != null && d.get("conversationId").getAsString().equals(viewing)) for (JsonElement m : open.getAsJsonArray("members"))
                    if (m.getAsJsonObject().get("id").getAsLong() == d.get("userId").getAsLong()) m.getAsJsonObject().addProperty("deliveredSeq", d.get("seq").getAsLong());
            }
            default -> { }
        }
    }

    /** The text to show: a muted player's message only says who it is from. */
    private String shown(JsonObject message) {
        return ServerChat.muted(os.settings().mutedServerPlayers, message) ? "Muted: " + ServerChat.author(message) : dev.craftphone.record.RecordingRegions.message(AccountApp.str(message, "body"));
    }

    private void markRead() {
        long seq = lastSeq();
        if (open == null || seq == 0) return;
        JsonObject b = new JsonObject();
        b.addProperty("seq", seq);
        os.backend().post("/api/v1/conversations/" + viewing + "/read", b);
    }

    private void send() {
        String text = compose.get().strip();
        if (text.isEmpty() || open == null) return;
        if (editing != null) {
            long id = editing.get("id").getAsLong(), conv = open.get("id").getAsLong();
            os.backend().encrypted(x -> x.edit(conv, id, text)).whenComplete((r, e) -> { if (e != null) error = BackendClient.message(e); else add(r, null); });
            editing = null;
            compose.clear();
            return;
        }
        Msg m = new Msg();
        m.clientId = UUID.randomUUID().toString();
        m.pending = true;
        m.data = new JsonObject();
        m.data.addProperty("body", text);
        JsonObject me = os.backend().me();
        m.data.add("sender", me == null ? new JsonObject() : me);
        if (replyTo != null) {
            JsonObject rp = new JsonObject();
            rp.addProperty("id", replyTo.get("id").getAsLong());
            rp.addProperty("body", AccountApp.str(replyTo, "body"));
            m.data.add("replyTo", rp);
        }
        messages.add(m);
        compose.clear();
        chatScroll.toBottom();
        post(m);
        replyTo = null;
    }

    private void post(Msg m) {
        Long reply = m.data.has("replyTo") ? m.data.getAsJsonObject("replyTo").get("id").getAsLong() : null;
        m.pending = true;
        m.failed = false;
        String conv = viewing;
        os.backend().encrypted(x -> x.send(Long.parseLong(conv), m.clientId, m.data.get("body").getAsString(), reply)).whenComplete((r, e) -> {
            if (!conv.equals(viewing)) return;
            if (e != null) { m.pending = false; m.failed = true; error = BackendClient.message(e); }
            else add(r, m.clientId);
        });
    }

    // ---------------- rendering ----------------

    @Override public void render(Ui ui, Rect a) {
        if (!os.backend().signedIn()) {
            Rect body = AppHeader.draw(ui, a, "Messages", null, null, null);
            AppHeader.empty(ui, body, "Sign in to chat", "Messages need a CraftPhone account. Open Account to sign in.");
            ui.button(new Rect(body.x() + 20, body.bottom() - 30, body.w() - 40, 16), "Open Account", true, () -> os.open("profile"));
            return;
        }
        if (open != null && encryption.open()) encryption.render(ui, a);
        else if (open != null) renderChat(ui, a);
        else if (picking) renderPicker(ui, a);
        else renderList(ui, a);
    }

    private void renderList(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Messages", null, "+ New", () -> { picking = true; creatingGroup = false; error = null; });
        if (error != null) ui.fit(error, body.x() + 8, body.bottom() - 10, body.w() - 16, ui.theme.muted());
        if (conversations.isEmpty()) { AppHeader.empty(ui, body, loadingList ? "Loading..." : "No conversations", loadingList ? null : "Start one with + New. You can message friends."); return; }
        ui.setClip(body);
        int y = body.y() - listScroll.offset();
        for (JsonElement e : conversations) {
            JsonObject c = e.getAsJsonObject();
            JsonObject last = c.has("lastMessage") && c.get("lastMessage").isJsonObject() ? c.getAsJsonObject("lastMessage") : null;
            int unread = c.has("unread") ? c.get("unread").getAsInt() : 0;
            String preview = last == null ? "No messages yet" : (last.get("deleted").getAsBoolean() ? "Message deleted" : (last.has("encrypted") && last.get("encrypted").getAsBoolean() ? "" : "(not encrypted) ") + shown(last));
            Rect r = new Rect(body.x() + 8, y, body.w() - 16, 28);
            ui.row(r, title(c), preview, last == null ? null : PhoneScreen.ago(last.get("createdAt").getAsLong()), () -> openChat(c));
            if (unread > 0) {
                String u = String.valueOf(unread);
                Gfx.round(ui.ctx, r.right() - ui.font.getWidth(u) - 12, r.y() + 15, ui.font.getWidth(u) + 6, 9, 4, ui.theme.accent());
                ui.text(u, r.right() - ui.font.getWidth(u) - 9, r.y() + 16, Ui.contrastOn(ui.theme.accent()));
            }
            y += 31;
        }
        listScroll.measure(conversations.size() * 31, body.h());
        ui.setClip(a);
    }

    private String title(JsonObject c) {
        if (c.get("type").getAsString().equals("group")) return AccountApp.str(c, "name");
        for (JsonElement m : c.getAsJsonArray("members")) {
            JsonObject u = m.getAsJsonObject();
            if (u.get("id").getAsLong() != os.backend().myId()) return AccountApp.str(u, "displayName");
        }
        return "Chat";
    }

    private void renderPicker(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, creatingGroup ? "New group" : "New message", () -> picking = false,
                creatingGroup ? "Create" : "Group", creatingGroup ? this::createGroup : () -> creatingGroup = true);
        int y = body.y();
        if (creatingGroup) { ui.input(new Rect(body.x() + 8, y, body.w() - 16, 16), groupName); y += 20; }
        List<JsonElement> friends = FriendsApp.cachedFriends();
        if (friends.isEmpty()) AppHeader.empty(ui, new Rect(body.x(), y, body.w(), body.bottom() - y), "No friends yet", "Add friends in the Friends app first.");
        for (JsonElement f : friends) {
            JsonObject u = f.getAsJsonObject().getAsJsonObject("user");
            long id = u.get("id").getAsLong();
            Rect r = new Rect(body.x() + 8, y, body.w() - 16, 18);
            if (creatingGroup) ui.toggle(r, AccountApp.str(u, "displayName"), groupPick.contains(id), () -> { if (!groupPick.remove(id)) groupPick.add(id); });
            else ui.row(r, AccountApp.str(u, "displayName"), null, "@" + AccountApp.str(u, "username"), () -> startDirect(id));
            y += 21;
            if (y > body.bottom() - 20) break;
        }
        if (error != null) ui.fit(error, body.x() + 8, body.bottom() - 10, body.w() - 16, ui.theme.muted());
    }

    private void renderChat(Ui ui, Rect a) {
        Theme t = ui.theme;
        boolean group = open.get("type").getAsString().equals("group");
        long convId = open.get("id").getAsLong();
        JsonObject server = ServerChat.server(open);
        long reached = server != null && server.has("deliveredSeq") ? server.get("deliveredSeq").getAsLong() : 0;
        Rect body = AppHeader.draw(ui, a, title(open), () -> { open = null; viewing = null; loadList(); },
                server != null || os.calls().active() ? null : "Call", () -> os.calls().start(convId),
                server != null || os.calls().active() ? null : "Video", () -> os.calls().start(convId, true));
        int inputH = 16, extra = (replyTo != null || editing != null) ? 12 : 0;
        var info = os.backend().encryption(convId);
        Rect lock = new Rect(body.x() + 8, body.y(), body.w() - 16, 11);
        ui.mark("Encryption status", lock);
        ui.scaledCentered(ui.trim(EncryptionPanel.status(info, os.backend().myId(), server), (int) (lock.w() / 0.75f)), lock.cx(), lock.y() + 2, 0.75f, info.problem() != null || !info.changed().isEmpty() || !info.added().isEmpty() ? t.danger() : t.muted());
        ui.onClick(lock, () -> encryption.show(open));
        Rect list = new Rect(body.x(), body.y() + 12, body.w(), body.h() - inputH - 20 - extra);
        int maxBubble = Math.round(list.w() * 0.74f);
        long myId = os.backend().myId();

        ui.setClip(list);
        int y = list.y() + 2 - chatScroll.offset();
        for (Msg m : new ArrayList<>(messages)) {
            JsonObject d = m.data;
            boolean mine = m.pending || m.failed || d.getAsJsonObject("sender").get("id").getAsLong() == myId;
            boolean deleted = d.has("deleted") && d.get("deleted").getAsBoolean();
            String text = deleted ? "Message deleted" : m.pending || m.failed ? dev.craftphone.record.RecordingRegions.message(AccountApp.str(d, "body")) : shown(d);
            List<OrderedText> lines = ui.font.wrapLines(Text.literal(text), maxBubble - 10);
            int w = 0;
            for (OrderedText l : lines) w = Math.max(w, ui.font.getWidth(l));
            String reply = d.has("replyTo") && d.get("replyTo").isJsonObject() ? "> " + dev.craftphone.record.RecordingRegions.message(AccountApp.str(d.getAsJsonObject("replyTo"), "body")) : null;
            String name = group && !mine ? AccountApp.str(d.getAsJsonObject("sender"), "displayName") : null;
            int headH = (name != null ? 10 : 0) + (reply != null ? 10 : 0);
            if (reply != null) w = Math.max(w, Math.min(maxBubble - 10, ui.font.getWidth(reply)));
            if (name != null) w = Math.max(w, ui.font.getWidth(name));
            int bh = lines.size() * 10 + 6 + headH;
            int bx = mine ? list.right() - 8 - w - 10 : list.x() + 8;
            Rect bubble = new Rect(bx, y, w + 10, bh);
            if (bubble.bottom() > list.y() && bubble.y() < list.bottom()) {
                int bg = mine ? (m.failed ? Theme.mix(t.danger(), t.card(), 0.4f) : t.accent()) : t.card();
                int fg = mine && !m.failed ? Ui.contrastOn(t.accent()) : t.text();
                Gfx.round(ui.ctx, bubble, 6, m.pending ? Theme.alpha(bg, 0xA0) : bg);
                int ty = y + 3;
                if (name != null) { ui.fit(name, bx + 5, ty, w, t.accent()); ty += 10; }
                if (reply != null) { ui.fit(reply, bx + 5, ty, w, Theme.alpha(fg, 0x99)); ty += 10; }
                for (OrderedText l : lines) { ui.ctx.drawText(ui.font, l, bx + 5, ty, deleted ? Theme.alpha(fg, 0x90) : fg, false); ty += 10; }
                boolean plain = !deleted && !(d.has("encrypted") && d.get("encrypted").getAsBoolean());
                String meta = m.failed ? "Not sent - click to retry" : m.pending ? "Sending..." : (plain ? "Not encrypted, " : !deleted && d.has("unknownKey") ? "New safety number, " : "") + (d.has("editedAt") && !d.get("editedAt").isJsonNull() ? "edited " : "") + PhoneScreen.ago(d.get("createdAt").getAsLong())
                        + (server == null || !mine || deleted ? "" : m.seq() <= reached ? ", delivered" : ", waiting");
                meta = ui.trim(meta, body.w() - 16);
                if (mine) ui.right(meta, bubble.right(), bubble.bottom() + 1, t.muted()); else ui.muted(meta, bubble.x(), bubble.bottom() + 1);
                ui.mark("message:" + m.seq(), bubble);
                ui.onClick(bubble, () -> {
                    if (m.failed) { post(m); return; }
                    if (!m.pending && !deleted) menu = menu == d ? null : d;
                });
            }
            y += bh + 13;
        }
        chatScroll.measure(y + chatScroll.offset() - list.y(), list.h());
        if (messages.isEmpty()) ui.centered("Say hello!", list.cx(), list.cy(), t.muted());
        long now = System.currentTimeMillis();
        typing.values().removeIf(until -> until < now);
        if (!typing.isEmpty()) ui.muted("typing...", list.x() + 10, list.bottom() - 10);
        ui.setClip(a);

        int iy = list.bottom() + 4;
        if (extra > 0) {
            String label = editing != null ? "Editing message" : "Replying: " + dev.craftphone.record.RecordingRegions.message(AccountApp.str(replyTo, "body"));
            ui.fit(label, a.x() + 10, iy, a.w() - 34, ui.theme.muted());
            ui.button(new Rect(a.right() - 20, iy - 2, 12, 11), "x", () -> { replyTo = null; if (editing != null) { editing = null; compose.clear(); } });
            iy += 12;
        }
        Rect in = new Rect(a.x() + 8, iy, a.w() - 50, inputH);
        ui.input(in, compose);
        if (focusCompose) { ui.focus(compose); focusCompose = false; }
        ui.button(new Rect(in.right() + 4, iy, 34, inputH), "Send", true, () -> { send(); ui.focus(compose); });
        if (ui.focused() == compose && !compose.isEmpty() && now - lastTypingSent > 3000) {
            lastTypingSent = now;
            JsonObject ev = new JsonObject();
            ev.addProperty("type", "typing");
            ev.addProperty("conversationId", open.get("id").getAsLong());
            os.backend().sendEvent(ev);
        }
        if (error != null) ui.fit(error, a.x() + 8, list.y(), a.w() - 16, ui.theme.muted());
        if (menu != null) renderMenu(ui, a, myId);
    }

    private void renderMenu(Ui ui, Rect a, long myId) {
        JsonObject d = menu;
        boolean mine = d.getAsJsonObject("sender").get("id").getAsLong() == myId;
        String player = mine ? null : ServerChat.author(d);
        boolean editable = mine && ServerChat.server(open) == null; // a Minecraft server has already shown the first version
        int n = editable ? 5 : mine || player != null ? 4 : 3;
        Rect p = new Rect(a.x() + 20, a.cy() - n * 9 - 6, a.w() - 40, n * 18 + 10);
        Gfx.shadow(ui.ctx, p, 8, 0x50);
        Gfx.round(ui.ctx, p, 8, ui.theme.surface());
        Rect b = new Rect(p.x() + 5, p.y() + 5, p.w() - 10, 15);
        long id = d.get("id").getAsLong();
        String text = d.has("unreadable") ? "" : AccountApp.str(d, "body");
        ui.button(b, "Reply", () -> { replyTo = d; menu = null; ui.focus(compose); });
        ui.button(b.offset(0, 18), "Copy text", () -> { MinecraftClient.getInstance().keyboard.setClipboard(text); menu = null; });
        if (mine) {
            if (editable) ui.button(b.offset(0, 36), "Edit", () -> { editing = d; replyTo = null; compose.set(text); menu = null; ui.focus(compose); });
            ui.button(b.offset(0, editable ? 54 : 36), "Delete for everyone", () -> {
                os.backend().delete("/api/v1/messages/" + id).whenComplete((r, e) -> { if (e != null) error = BackendClient.message(e); else add(r.getAsJsonObject(), null); });
                menu = null;
            });
            ui.button(b.offset(0, editable ? 72 : 54), "Cancel", () -> menu = null);
        } else {
            ui.button(b.offset(0, 36), "Report", () -> {
                JsonObject r = new JsonObject();
                r.addProperty("messageId", id);
                r.addProperty("reason", "Reported from chat");
                os.backend().post("/api/v1/reports", r).whenComplete((x, e) -> error = e != null ? BackendClient.message(e) : d.has("encrypted") && d.get("encrypted").getAsBoolean() ? "Reported. Moderators can't read this message." : "Reported to moderators.");
                menu = null;
            });
            if (player != null) {
                List<String> muted = os.settings().mutedServerPlayers;
                boolean off = muted.contains(ServerChat.key(player));
                ui.mark("Mute player", b.offset(0, 54));
                ui.button(b.offset(0, 54), ui.trim((off ? "Unmute " : "Mute ") + player.substring(0, player.indexOf('@')), b.w() - 6), () -> {
                    if (off) muted.remove(ServerChat.key(player)); else muted.add(ServerChat.key(player));
                    os.saveSettings();
                    menu = null;
                });
            }
        }
    }

    @Override public boolean back() {
        if (menu != null) { menu = null; return true; }
        if (open != null && encryption.open()) { encryption.close(); return true; }
        if (open != null) { open = null; viewing = null; loadList(); return true; }
        if (picking) { picking = false; return true; }
        return false;
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (encryption.open()) encryption.scroll(amount);
        else (open != null ? chatScroll : listScroll).scroll(amount);
        return true;
    }
}
