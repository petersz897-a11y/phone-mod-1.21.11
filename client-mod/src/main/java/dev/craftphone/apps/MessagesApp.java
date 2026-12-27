package dev.craftphone.apps;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.net.BackendClient;
import dev.craftphone.net.Outbox;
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

    private static final int PAGE = 60, CATCH_UP = 100;

    private final Scroll listScroll = new Scroll(), chatScroll = new Scroll();
    private final TextInput compose = new TextInput(2000, false).placeholder("Message").onSubmit(s -> send());
    private final TextInput groupName = new TextInput(40, false).placeholder("Group name");
    private final Consumer<JsonObject> listener = this::onEvent;
    private JsonArray conversations = new JsonArray();
    private JsonObject open; // open conversation
    private final List<JsonObject> messages = new ArrayList<>(); // stored ones, oldest first; what is still to be sent is in the outbox
    private final Map<Long, Long> typing = new HashMap<>(); // userId -> until
    private final Set<Long> groupPick = new HashSet<>();
    private JsonObject replyTo, editing, menu;
    private boolean picking, creatingGroup, loadingList;
    private boolean moreAbove, loadingAbove; // older messages than the ones shown
    private long lastTypingSent;
    private boolean stickToBottom; // after sending, once the new bubble has been measured
    private String error;
    private String pendingTarget;
    private boolean focusCompose;
    private final Set<JsonObject> addedAbove = new HashSet<>(); // just loaded: their height is added to the scroll position when it is known
    private final EncryptionPanel encryption = new EncryptionPanel();

    @Override public void onOpen() {
        os.backend().addListener(listener);
        os.backend().outbox().onSent((i, m) -> { if (open != null && i.conversation == openId()) add(m); });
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
        if (conversations.isEmpty()) os.backend().kept("chats").thenAccept(saved -> { // shown until, or unless, the server answers
            if (saved != null && conversations.isEmpty()) { conversations = JsonParser.parseString(saved).getAsJsonArray(); tryOpenPending(); }
        });
        os.backend().get("/api/v1/conversations").whenComplete((r, e) -> {
            loadingList = false;
            if (e != null) { error = conversations.isEmpty() ? BackendClient.message(e) : null; return; } // the banner says that it is offline
            conversations = r.getAsJsonArray();
            os.backend().keep("chats", conversations.toString());
            if (open != null) for (JsonElement c : conversations) if (c.getAsJsonObject().get("id").getAsLong() == openId()) open = c.getAsJsonObject();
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
        typing.clear();
        moreAbove = loadingAbove = false;
        replyTo = editing = menu = null;
        error = null;
        focusCompose = true;
        encryption.close();
        os.notifications().markAppRead("messages");
        os.backend().kept("chat-" + id).thenAccept(saved -> {
            if (saved == null || !isOpen(id) || !messages.isEmpty()) return;
            for (JsonElement m : JsonParser.parseString(saved).getAsJsonArray()) add(m.getAsJsonObject());
            chatScroll.toBottom();
        });
        loadLatest(id);
    }

    private long openId() { return open.get("id").getAsLong(); }
    /** Answers can arrive after the user went on to another chat. */
    private boolean isOpen(long id) { return open != null && openId() == id; }

    private void loadLatest(long id) {
        os.backend().get("/api/v1/conversations/" + id + "/messages?limit=" + PAGE).whenComplete((r, e) -> {
            if (!isOpen(id)) return;
            if (e != null) { if (messages.isEmpty()) error = BackendClient.message(e); return; }
            messages.clear(); // the saved ones may be from long ago and leave a gap
            for (JsonElement m : r.getAsJsonArray()) add(m.getAsJsonObject());
            moreAbove = r.getAsJsonArray().size() == PAGE;
            os.backend().keep("chat-" + id, r.toString());
            error = null;
            chatScroll.toBottom();
            markRead();
        });
    }

    private static long seq(JsonObject m) { return m.get("seq").getAsLong(); }
    private long lastSeq() { return messages.isEmpty() ? 0 : seq(messages.get(messages.size() - 1)); }

    /** Adds a stored message or replaces its older version. */
    private void add(JsonObject m) {
        messages.removeIf(x -> seq(x) == seq(m));
        messages.add(m);
        messages.sort(java.util.Comparator.comparingLong(MessagesApp::seq));
    }

    private void fillGap() {
        if (open == null) return;
        long id = openId();
        if (messages.isEmpty()) { loadLatest(id); return; }
        os.backend().get("/api/v1/conversations/" + id + "/messages?after=" + lastSeq() + "&limit=" + CATCH_UP).whenComplete((r, e) -> {
            if (e != null || !isOpen(id)) return;
            boolean bottom = chatScroll.atBottom();
            for (JsonElement m : r.getAsJsonArray()) add(m.getAsJsonObject());
            if (bottom) chatScroll.toBottom();
            if (r.getAsJsonArray().size() == CATCH_UP) fillGap();
        });
    }

    private void loadAbove() {
        if (!moreAbove || loadingAbove || messages.isEmpty()) return;
        loadingAbove = true;
        long id = openId();
        os.backend().get("/api/v1/conversations/" + id + "/messages?before=" + seq(messages.get(0)) + "&limit=" + PAGE).whenComplete((r, e) -> {
            if (!isOpen(id)) return;
            loadingAbove = false;
            if (e != null) { error = BackendClient.message(e); return; }
            moreAbove = r.getAsJsonArray().size() == PAGE;
            for (JsonElement m : r.getAsJsonArray()) { add(m.getAsJsonObject()); addedAbove.add(m.getAsJsonObject()); }
        });
    }

    private void onEvent(JsonObject ev) {
        String type = ev.get("type").getAsString();
        JsonObject d = ev.has("data") && ev.get("data").isJsonObject() ? ev.getAsJsonObject("data") : null;
        switch (type) {
            case "ready" -> { if (open != null) { fillGap(); markRead(); } loadList(); }
            case "conversation.new", "conversation.updated" -> loadList();
            case "message.new", "message.updated" -> {
                if (open != null && d.get("conversationId").getAsString().equals(viewing)) {
                    boolean bottom = chatScroll.atBottom();
                    long seq = d.get("seq").getAsLong();
                    if (type.equals("message.new") && seq > lastSeq() + 1 && lastSeq() > 0) fillGap();
                    add(d);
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
        os.backend().post("/api/v1/conversations/" + openId() + "/read", b);
    }

    private void send() {
        String text = compose.get().strip();
        if (text.isEmpty() || open == null) return;
        if (editing != null) {
            JsonObject before = editing;
            long id = editing.get("id").getAsLong(), conv = openId();
            os.backend().encrypted(x -> x.edit(conv, id, text)).whenComplete((r, e) -> {
                if (!isOpen(conv)) return;
                if (e == null) { add(r); return; }
                error = "Not changed: " + BackendClient.message(e);
                if (compose.isEmpty() && editing == null) { editing = before; compose.set(text); } // nothing typed is lost
            });
            editing = null;
            compose.clear();
            return;
        }
        if (!os.backend().outbox().add(openId(), text, replyTo == null ? null : (Long) replyTo.get("id").getAsLong(), replyTo == null ? null : AccountApp.str(replyTo, "body"))) {
            error = "Too many texts are waiting to be sent.";
            return;
        }
        error = null;
        compose.clear();
        replyTo = null;
        stickToBottom = true;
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
        int banner = AppHeader.offline(ui, body);
        body = new Rect(body.x(), body.y() + banner, body.w(), body.h() - banner);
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
        long reached = deliveredTo();
        Rect body = AppHeader.draw(ui, a, title(open), () -> { open = null; viewing = null; loadList(); },
                server != null || os.calls().active() ? null : "Call", () -> os.calls().start(convId),
                server != null || os.calls().active() ? null : "Video", () -> os.calls().start(convId, true));
        int inputH = 16, extra = (replyTo != null || editing != null) ? 12 : 0;
        var info = os.backend().encryption(convId);
        Rect lock = new Rect(body.x() + 8, body.y(), body.w() - 16, 11);
        ui.mark("Encryption status", lock);
        ui.scaledCentered(ui.trim(EncryptionPanel.status(info, os.backend().myId(), server), (int) (lock.w() / 0.75f)), lock.cx(), lock.y() + 2, 0.75f, info.problem() != null || !info.changed().isEmpty() || !info.added().isEmpty() ? t.danger() : t.muted());
        ui.onClick(lock, () -> encryption.show(open));
        int top = 12 + AppHeader.offline(ui, new Rect(body.x(), body.y() + 12, body.w(), 0));
        Rect list = new Rect(body.x(), body.y() + top, body.w(), body.h() - inputH - 8 - top - extra);
        int maxBubble = Math.round(list.w() * 0.74f);
        long myId = os.backend().myId();

        ui.setClip(list);
        int scrolled = chatScroll.offset(), y = list.y() + 2 - scrolled, above = 0;
        List<JsonObject> shown = new ArrayList<>(messages);
        Map<JsonObject, Outbox.Item> unsent = new java.util.IdentityHashMap<>();
        for (Outbox.Item i : os.backend().outbox().of(convId)) { JsonObject d = bubble(i); unsent.put(d, i); shown.add(d); }
        for (JsonObject d : shown) {
            Outbox.Item waiting = unsent.get(d);
            boolean failed = waiting != null && waiting.refused != null;
            boolean mine = waiting != null || d.getAsJsonObject("sender").get("id").getAsLong() == myId;
            boolean deleted = d.has("deleted") && d.get("deleted").getAsBoolean();
            String text = deleted ? "Message deleted" : waiting != null ? dev.craftphone.record.RecordingRegions.message(AccountApp.str(d, "body")) : shown(d);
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
                int bg = mine ? (failed ? Theme.mix(t.danger(), t.card(), 0.4f) : t.accent()) : t.card();
                int fg = mine && !failed ? Ui.contrastOn(t.accent()) : t.text();
                Gfx.round(ui.ctx, bubble, 6, waiting != null && !failed ? Theme.alpha(bg, 0xA0) : bg);
                int ty = y + 3;
                if (name != null) { ui.fit(name, bx + 5, ty, w, t.accent()); ty += 10; }
                if (reply != null) { ui.fit(reply, bx + 5, ty, w, Theme.alpha(fg, 0x99)); ty += 10; }
                for (OrderedText l : lines) { ui.ctx.drawText(ui.font, l, bx + 5, ty, deleted ? Theme.alpha(fg, 0x90) : fg, false); ty += 10; }
                boolean plain = !deleted && !(d.has("encrypted") && d.get("encrypted").getAsBoolean());
                String meta = failed ? "Not sent - click for options" : waiting != null ? (waiting.sending && os.backend().state() == BackendClient.State.ONLINE ? "Sending..." : "Waiting for a connection") : (plain ? "Not encrypted, " : !deleted && d.has("unknownKey") ? "New safety number, " : "") + (d.has("editedAt") && !d.get("editedAt").isJsonNull() ? "edited " : "") + PhoneScreen.ago(d.get("createdAt").getAsLong())
                        + (!mine || deleted ? "" : seq(d) <= reached ? ", delivered" : ", sent");
                meta = ui.trim(meta, body.w() - 16);
                if (mine) ui.right(meta, bubble.right(), bubble.bottom() + 1, t.muted()); else ui.muted(meta, bubble.x(), bubble.bottom() + 1);
                ui.mark(waiting != null ? "message:unsent" : "message:" + seq(d), bubble);
                ui.onClick(bubble, () -> {
                    if (waiting != null) { if (failed) refused = waiting; }
                    else if (!deleted) menu = menu == d ? null : d;
                });
            }
            y += bh + 13;
            if (addedAbove.remove(d)) above += bh + 13;
        }
        chatScroll.measure(y + scrolled - list.y(), list.h());
        if (above > 0) chatScroll.shift(above);
        if (stickToBottom) { stickToBottom = false; chatScroll.toBottom(); }
        if (loadingAbove) ui.centered("Loading older messages...", list.cx(), list.y() + 2, t.muted());
        if (shown.isEmpty()) ui.centered("Say hello!", list.cx(), list.cy(), t.muted());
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
        if (refused != null) renderRefused(ui, a);
    }

    /** Up to where every other member's phone has the messages, as far as they let others see that. */
    private long deliveredTo() {
        long all = Long.MAX_VALUE;
        for (JsonElement e : open.getAsJsonArray("members")) {
            JsonObject m = e.getAsJsonObject();
            if (m.get("id").getAsLong() != os.backend().myId()) all = Math.min(all, m.has("deliveredSeq") ? m.get("deliveredSeq").getAsLong() : 0);
        }
        return all == Long.MAX_VALUE ? 0 : all;
    }

    private static JsonObject bubble(Outbox.Item i) {
        JsonObject d = new JsonObject();
        d.addProperty("body", i.text);
        if (i.replyTo != null) { JsonObject r = new JsonObject(); r.addProperty("body", i.replyText); d.add("replyTo", r); }
        return d;
    }

    private Outbox.Item refused; // its options are open

    private void renderRefused(Ui ui, Rect a) {
        Outbox.Item i = refused;
        Rect p = new Rect(a.x() + 20, a.cy() - 48, a.w() - 40, 96);
        Gfx.shadow(ui.ctx, p, 8, 0x50);
        Gfx.round(ui.ctx, p, 8, ui.theme.surface());
        ui.onClick(a, () -> refused = null);
        ui.wrapped(i.refused, p.x() + 8, p.y() + 6, p.w() - 16, ui.theme.muted());
        Rect b = new Rect(p.x() + 5, p.bottom() - 56, p.w() - 10, 15);
        ui.button(b, "Try again", true, () -> { os.backend().outbox().retry(i); refused = null; });
        ui.button(b.offset(0, 18), "Delete", () -> { os.backend().outbox().discard(i); refused = null; });
        ui.button(b.offset(0, 36), "Cancel", () -> refused = null);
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
                os.backend().delete("/api/v1/messages/" + id).whenComplete((r, e) -> { if (e != null) error = BackendClient.message(e); else if (isOpen(r.getAsJsonObject().get("conversationId").getAsLong())) add(r.getAsJsonObject()); });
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
        if (menu != null || refused != null) { menu = null; refused = null; return true; }
        if (open != null && encryption.open()) { encryption.close(); return true; }
        if (open != null) { open = null; viewing = null; loadList(); return true; }
        if (picking) { picking = false; return true; }
        return false;
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (encryption.open()) encryption.scroll(amount);
        else (open != null ? chatScroll : listScroll).scroll(amount);
        if (open != null && amount > 0 && chatScroll.atTop()) loadAbove();
        return true;
    }
}
