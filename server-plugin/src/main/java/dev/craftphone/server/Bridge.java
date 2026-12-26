package dev.craftphone.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.e2ee.E2ee;
import dev.craftphone.e2ee.E2eeException;
import dev.craftphone.net.ApiException;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Carries text between the players of this server and phones. It knows nothing about Minecraft; {@link Game} shows what
 * it has to say. All state belongs to one thread. Messages are saved before they are confirmed to anyone, so a crash or
 * a lost connection delays them but does not lose them; after a crash a player may see one twice.
 */
final class Bridge implements AutoCloseable {
    enum Kind { FROM_PHONE, FAILED, DELIVERED }

    /** The players. The answer says whether the player was there to see it. */
    interface Game {
        CompletableFuture<Boolean> show(UUID player, Kind kind, String contact, String text, long at);
        void tellAdmins(String text);
    }

    private record Contact(long id, String name, boolean bridge) {}

    private static final Pattern NAMED = Pattern.compile("^@(\\S{1,32})\\s+(.+)$", Pattern.DOTALL), OURS = Pattern.compile("^\\[([^@\\]]+)@([^\\]]+)] (.*)$", Pattern.DOTALL);
    private static final String NO_RELAY = "The relay can't be reached right now. Try again later";
    private static final long TICK_MS = 15_000, MAX_BACKOFF_MS = 300_000, MINUTE_MS = 60_000, NOT_READY_MS = 600_000, UNCONFIRMED_MS = TimeUnit.DAYS.toMillis(30);
    private static final int REFRESH_TICKS = 40, PAGE = 100, MAX_WAITING_PER_PLAYER = 20, MAX_INBOX_PER_PLAYER = 50, MAX_SHOWN = 1000;

    private final Settings settings;
    private final Path dir, file;
    private final Game game;
    private final Logger log;
    private final Relay relay;
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "CraftPhone-Relay"); t.setDaemon(true); return t; });
    private final Saved saved;
    private final Map<Long, Contact> contacts = new HashMap<>();
    private final Map<Long, Long> chats = new HashMap<>(); // conversation -> contact
    private final Set<UUID> here = new HashSet<>(), showing = new HashSet<>();
    private final Map<Object, Deque<Long>> recent = new HashMap<>();
    private final Map<Long, Long> notReady = new HashMap<>(); // phones without encryption keys yet -> when to try again
    private volatile List<String> names = List.of();
    private volatile boolean online;
    private E2ee e2ee;
    private String account;
    private long me;
    private int failures, ticks;
    private String lastProblem;

    Bridge(Settings settings, Path dir, Game game, Logger log) throws IOException {
        this.settings = settings; this.dir = dir; this.game = game; this.log = log;
        this.file = dir.resolve("messages.json");
        this.saved = Saved.load(file);
        this.relay = new Relay(settings);
    }

    void start() {
        thread.execute(this::connect);
        thread.scheduleWithFixedDelay(() -> guarded(this::tick), TICK_MS, TICK_MS, TimeUnit.MILLISECONDS);
    }

    boolean online() { return online; }
    /** For tab completion; never blocks. */
    List<String> contactNames() { return names; }

    // ---- connection ----

    private void connect() {
        if (thread.isShutdown()) return;
        try {
            JsonObject user = relay.signIn();
            openE2ee(user);
            e2ee.start().get(60, TimeUnit.SECONDS);
            relay.listen(e -> run(() -> event(e)), () -> run(this::closed));
            online = true;
            refresh();
            relay.call("POST", "/api/v1/auth/sessions/revoke-others", null); // this server's sessions from before a restart
            if (failures > 0 || lastProblem != null) log.info("Connected to the relay again");
            else log.info("Connected to the relay as {}", settings.name());
            failures = 0;
            lastProblem = null;
            flushOutbox();
        } catch (Exception e) {
            online = false;
            relay.disconnect();
            retryLater(reason(e));
        }
    }

    private void retryLater(String why) {
        if (thread.isShutdown()) return;
        if (!why.equals(lastProblem)) log.warn("Not connected to the relay: {}. Trying again; messages are kept until then", why);
        lastProblem = why;
        long delay = Math.min(MAX_BACKOFF_MS, 5_000L << Math.min(failures++, 6));
        thread.schedule(this::connect, delay + (long) (Math.random() * 1000), TimeUnit.MILLISECONDS);
    }

    private void closed() {
        if (!online) return; // connect() is dealing with it
        online = false;
        retryLater("the connection was closed");
    }

    private void openE2ee(JsonObject user) {
        me = user.get("id").getAsLong();
        String who = me + "-" + user.get("createdAt").getAsLong(); // a new relay database gives the same ids to others
        if (who.equals(account)) return;
        if (e2ee != null) e2ee.close();
        account = who;
        e2ee = new E2ee(me, dir.resolve("keys").resolve(who), new KeyFile(dir.resolve("key.txt")), "server", relay::call, c -> { });
    }

    private void tick() {
        if (!online) return;
        relay.ping();
        if (++ticks % REFRESH_TICKS == 0) refresh();
        flushOutbox();
        recent.values().removeIf(q -> q.isEmpty() || q.getLast() < System.currentTimeMillis() - MINUTE_MS);
    }

    /** Reads who our contacts are and everything that arrived since we last looked. */
    private void refresh() {
        JsonArray friends = relay.call("GET", "/api/v1/friends", null).getAsJsonArray(); // first: without an answer the known contacts stay
        contacts.clear();
        for (JsonElement f : friends) {
            JsonObject u = f.getAsJsonObject().getAsJsonObject("user");
            contacts.put(u.get("id").getAsLong(), new Contact(u.get("id").getAsLong(), u.get("username").getAsString(), u.has("bridge")));
        }
        names = contacts.values().stream().map(Contact::name).sorted().toList();
        for (JsonElement e : reveal(relay.call("GET", "/api/v1/conversations", null)).getAsJsonArray()) {
            JsonObject c = e.getAsJsonObject();
            if (!note(c)) continue;
            long conv = c.get("id").getAsLong();
            if (c.get("lastMessage").isJsonObject() && c.getAsJsonObject("lastMessage").get("seq").getAsLong() > saved.talk(chats.get(conv)).read) catchUp(conv);
        }
    }

    /** Remembers whose chat this is and how far both sides got. False for chats that are not with a contact. */
    private boolean note(JsonObject conversation) {
        if (!conversation.get("type").getAsString().equals("direct")) return false;
        long conv = conversation.get("id").getAsLong(), mine = 0, theirs = 0;
        Contact other = null;
        for (JsonElement e : conversation.getAsJsonArray("members")) {
            JsonObject m = e.getAsJsonObject();
            long seq = m.has("deliveredSeq") ? m.get("deliveredSeq").getAsLong() : 0;
            if (m.get("id").getAsLong() == me) mine = seq;
            else { other = contacts.get(m.get("id").getAsLong()); theirs = seq; }
        }
        if (other == null) return false;
        chats.put(conv, other.id());
        Saved.Talk t = saved.talk(other.id());
        t.read = Math.max(t.read, mine);
        delivered(other.id(), theirs);
        return true;
    }

    // ---- from phones ----

    private void event(JsonObject e) {
        JsonObject d = e.has("data") && e.get("data").isJsonObject() ? e.getAsJsonObject("data") : new JsonObject();
        switch (e.get("type").getAsString()) {
            case "message.new" -> {
                long conv = d.get("conversationId").getAsLong();
                if (d.getAsJsonObject("sender").get("id").getAsLong() == me) return;
                if (!chats.containsKey(conv)) refresh();
                else catchUp(conv);
            }
            case "message.updated" -> {
                long id = d.get("id").getAsLong();
                if (d.get("deleted").getAsBoolean() && saved.inbox.removeIf(i -> i.message() == id)) save(); // taken back before the player saw it
            }
            case "receipt.delivered" -> { if (chats.containsKey(d.get("conversationId").getAsLong())) delivered(d.get("userId").getAsLong(), d.get("seq").getAsLong()); }
            case "e2ee.changed" -> e2ee.changed(d.get("conversationId").getAsLong()); // failing is fine: it is tried again before the next message
            case "friend.request" -> {
                String who = d.getAsJsonObject("from").get("username").getAsString();
                log.info("{} asks to connect their phone with this server", who);
                game.tellAdmins(who + " asks to connect their phone with this server. To allow it: /phone add " + who);
            }
            case "friend.accepted" -> { refresh(); game.tellAdmins(d.getAsJsonObject("user").get("username").getAsString() + " is now a contact of this server"); }
            case "friend.removed" -> refresh();
            case "presence" -> { // the phone came online, so it may have its keys now
                if (d.get("online").getAsBoolean() && notReady.remove(d.get("userId").getAsLong()) != null) thread.schedule(() -> guarded(this::flushOutbox), 5, TimeUnit.SECONDS);
            }
            default -> { }
        }
    }

    private void catchUp(long conv) {
        long phone = chats.get(conv);
        Contact from = contacts.get(phone);
        if (from == null) return;
        Saved.Talk t = saved.talk(phone);
        while (true) {
            JsonArray page = reveal(relay.call("GET", "/api/v1/conversations/" + conv + "/messages?after=" + t.read + "&limit=" + PAGE, null)).getAsJsonArray();
            boolean theirs = false;
            for (JsonElement e : page) {
                JsonObject m = e.getAsJsonObject();
                if (m.getAsJsonObject("sender").get("id").getAsLong() == phone) {
                    theirs = true;
                    if (!m.get("deleted").getAsBoolean()) receive(from, t, m);
                }
                t.read = m.get("seq").getAsLong();
            }
            if (page.isEmpty()) break;
            save(); // before the phone is told that it arrived
            if (theirs) {
                JsonObject b = new JsonObject();
                b.addProperty("seq", t.read);
                relay.call("POST", "/api/v1/conversations/" + conv + "/delivered", b);
            }
            if (page.size() < PAGE) break;
        }
        for (UUID p : List.copyOf(here)) flushInbox(p);
        flushOutbox(); // our notes
    }

    private void receive(Contact from, Saved.Talk t, JsonObject m) {
        if (!m.get("encrypted").getAsBoolean()) { log.warn("Ignored an unencrypted message from {}", from.name()); return; }
        if (m.has("unreadable")) { answer(from, "A message could not be read here and was not delivered. Please send it again."); return; }
        if (m.has("unknownKey")) log.info("{} writes from a new phone or a new installation", from.name());
        String text = clean(m.get("body").getAsString()), sender = from.name();
        if (from.bridge()) { // another Minecraft server with this plugin: its players' names come first
            Matcher their = OURS.matcher(text);
            if (their.matches()) { sender = their.group(1) + "@" + from.name(); text = their.group(3); }
        }
        String name = t.partner;
        Matcher named = NAMED.matcher(text);
        if (named.matches()) { name = named.group(1); text = named.group(2); }
        else if (from.bridge()) name = "";
        else if (m.has("replyTo")) {
            Matcher quoted = OURS.matcher(m.getAsJsonObject("replyTo").get("body").getAsString());
            name = quoted.matches() ? quoted.group(1) : "";
        }
        String problem = place(from, sender, name, text, m.get("id").getAsLong(), Math.min(m.get("createdAt").getAsLong(), System.currentTimeMillis()));
        if (problem != null) answer(from, problem);
        if (named.matches() || m.has("replyTo")) { if (name != null && !name.isEmpty() && saved.players.containsKey(name.toLowerCase(Locale.ROOT))) t.partner = name; }
    }

    /** Puts a phone's message in the player's inbox. Returns what the phone has to know, or null. */
    private String place(Contact from, String sender, String name, String text, long message, long at) {
        // By when they were written: what waited on the relay while this server was off is not a flood.
        if (tooMany("in " + from.id(), settings.incomingPerMinute(), at)) return tooMany("told " + from.id(), 1, at) ? null : "Too many messages at once. This one and the next ones are not delivered; wait a minute.";
        if (name == null || name.isEmpty()) return "Who is this for? Start with @ and the player's name, or reply to one of their messages. It was not delivered.";
        Saved.Person p = saved.players.get(name.toLowerCase(Locale.ROOT));
        if (p == null) return "There is no player " + name + " on " + settings.name() + ". It was not delivered.";
        if (saved.blocks(p.id(), from.id())) return "It could not be delivered to " + p.name() + ".";
        List<Saved.In> waiting = saved.inbox.stream().filter(i -> i.to().equals(p.id())).toList();
        if (waiting.size() >= MAX_INBOX_PER_PLAYER) return p.name() + " has too many messages waiting. It was not delivered.";
        saved.inbox.add(new Saved.In(message, p.id(), sender, text, at));
        boolean told = waiting.stream().anyMatch(i -> sender.equals(i.contact()));
        return here.contains(p.id()) || told ? null : p.name() + " is not on " + settings.name() + " right now and gets this when they join.";
    }

    /** A note to a phone from the plugin itself. Never to another server: two plugins would answer each other forever. */
    private void answer(Contact to, String text) {
        if (to.bridge()) { log.info("Not delivered from {}: {}", to.name(), text); return; }
        Saved.Out o = new Saved.Out();
        o.to = to.id(); o.toName = to.name(); o.text = text; o.at = System.currentTimeMillis();
        saved.outbox.add(o);
    }

    private void flushInbox(UUID player) {
        if (!here.contains(player) || !showing.add(player)) return;
        List<Saved.In> waiting = saved.inbox.stream().filter(i -> i.to().equals(player)).toList();
        List<CompletableFuture<Boolean>> shown = new ArrayList<>();
        for (Saved.In i : waiting) shown.add(game.show(player, i.contact() == null ? Kind.FAILED : Kind.FROM_PHONE, i.contact(), i.text(), i.at()));
        CompletableFuture.allOf(shown.toArray(CompletableFuture[]::new)).whenComplete((v, e) -> run(() -> {
            showing.remove(player);
            for (int k = 0; k < waiting.size(); k++) {
                if (shown.get(k).isCompletedExceptionally() || !shown.get(k).join()) continue;
                saved.inbox.remove(waiting.get(k));
                if (waiting.get(k).contact() != null) saved.lastContact.put(player, waiting.get(k).contact());
            }
            if (waiting.isEmpty()) return;
            save();
            if (shown.stream().allMatch(s -> !s.isCompletedExceptionally() && s.join())) flushInbox(player); // more may have come in the meantime
        }));
    }

    // ---- to phones ----

    /** Accepts a player's message. The answer is what to tell them; delivery is reported later through {@link Game}. */
    CompletableFuture<String> send(UUID player, String playerName, String contact, String text) {
        return ask(() -> {
            String who = contact != null ? contact : saved.lastContact.get(player);
            if (who == null) return "Nobody has written to you yet. Use /phone msg <contact> <text>";
            String prefix = "";
            if (who.contains("@")) { prefix = "@" + who.substring(0, who.indexOf('@')) + " "; who = who.substring(who.indexOf('@') + 1); } // a player of another server
            String wanted = who;
            Contact to = contacts.values().stream().filter(c -> c.name().equalsIgnoreCase(wanted)).findFirst().orElse(null);
            if (to == null) return online ? "This server has no contact " + who + ". See /phone contacts" : "The relay can't be reached and " + who + " is not known yet. Nothing was sent; try again later";
            String body = clean(text);
            if (body.isEmpty()) return "There is no text in that message";
            if (body.length() > settings.maxLength()) return "That is too long: " + body.length() + " of " + settings.maxLength() + " characters";
            if (saved.outbox.stream().filter(o -> player.equals(o.from) && o.seq == 0).count() >= MAX_WAITING_PER_PLAYER) return "You have too many messages waiting. Try again when they are sent";
            if (tooMany(player, settings.perMinute(), System.currentTimeMillis())) return "You are sending too many messages. Wait a minute";
            Saved.Out o = new Saved.Out();
            o.from = player; o.to = to.id(); o.toName = to.name(); o.at = System.currentTimeMillis();
            o.text = "[" + playerName + "@" + settings.name() + "] " + prefix + body;
            saved.outbox.add(o);
            Saved.Talk t = saved.talk(to.id());
            t.partner = t.partner == null || t.partner.equalsIgnoreCase(playerName) ? playerName : "";
            saved.lastContact.put(player, contact != null && contact.contains("@") ? contact : prefix.isEmpty() ? to.name() : prefix.substring(1).strip() + "@" + to.name());
            save();
            thread.execute(() -> guarded(this::flushOutbox)); // after the answer
            return (online ? "To " : "Saved, the relay can't be reached right now. To ") + to.name() + ": " + body;
        });
    }

    private void flushOutbox() {
        if (!online) return;
        long now = System.currentTimeMillis();
        boolean changed = saved.outbox.removeIf(o -> o.seq > 0 && (o.from == null || now - o.at > UNCONFIRMED_MS));
        Set<Long> notNow = new HashSet<>(); // keeps the order within a chat
        for (Saved.Out o : List.copyOf(saved.outbox)) {
            if (o.seq > 0 || notNow.contains(o.to) || notReady.getOrDefault(o.to, 0L) > now) continue;
            try {
                if (!contacts.containsKey(o.to)) throw new ApiException(403, "not_friends", o.toName + " is no longer a contact of this server");
                JsonObject m = await(e2ee.send(chatWith(o.to), o.clientId, o.text, null));
                o.seq = m.get("seq").getAsLong();
                o.text = null;
                changed = true;
                save(); // now, so that a crash can't send it twice
            } catch (Exception e) {
                Throwable cause = unwrap(e);
                boolean refused = cause instanceof ApiException a && a.status >= 400 && a.status < 500 && a.status != 401 && a.status != 409 && a.status != 429;
                boolean expired = now - o.at > TimeUnit.HOURS.toMillis(settings.keepTryingHours());
                if (refused || expired) { fail(o, expired && !refused ? "it could not be sent for " + settings.keepTryingHours() + " hours: " + reason(cause) : reason(cause)); changed = true; continue; }
                if (!(cause instanceof E2eeException)) { log.info("Messages wait for the relay: {}", reason(cause)); break; }
                notNow.add(o.to);
                notReady.put(o.to, now + NOT_READY_MS);
                log.info("Messages to {} wait: {}", o.toName, reason(cause));
            }
        }
        if (changed) save();
    }

    private void fail(Saved.Out o, String why) {
        saved.outbox.remove(o);
        if (o.from == null) return;
        Matcher ours = OURS.matcher(o.text);
        saved.inbox.add(new Saved.In(0, o.from, null, "Not sent to " + o.toName + " (" + why + "): " + (ours.matches() ? ours.group(3) : o.text), System.currentTimeMillis()));
        flushInbox(o.from);
    }

    private void delivered(long phone, long seq) {
        List<Saved.Out> arrived = saved.outbox.stream().filter(o -> o.to == phone && o.seq > 0 && o.seq <= seq).toList();
        if (arrived.isEmpty()) return;
        saved.outbox.removeAll(arrived);
        save();
        Set<UUID> told = new HashSet<>(); // one line, however many of a player's messages arrived together
        for (Saved.Out o : arrived) if (o.from != null && here.contains(o.from) && told.add(o.from)) game.show(o.from, Kind.DELIVERED, o.toName, "", o.at);
    }

    private long chatWith(long phone) {
        for (Map.Entry<Long, Long> e : chats.entrySet()) if (e.getValue() == phone) return e.getKey();
        JsonObject b = new JsonObject();
        b.addProperty("userId", phone);
        JsonObject c = reveal(relay.call("POST", "/api/v1/conversations/direct", b)).getAsJsonObject();
        note(c);
        return c.get("id").getAsLong();
    }

    // ---- players and commands ----

    void joined(UUID player, String name) {
        run(() -> {
            here.add(player);
            Saved.Person p = new Saved.Person(player, name);
            if (!p.equals(saved.players.put(name.toLowerCase(Locale.ROOT), p))) {
                saved.players.entrySet().removeIf(e -> e.getValue().id().equals(player) && !e.getKey().equals(name.toLowerCase(Locale.ROOT))); // renamed: the old name may become someone else's
                save();
            }
            flushInbox(player);
        });
    }

    void left(UUID player) { run(() -> here.remove(player)); }

    CompletableFuture<String> status(UUID player) {
        return ask(() -> {
            long waiting = saved.outbox.stream().filter(o -> player.equals(o.from) && o.seq == 0).count(), sent = saved.outbox.stream().filter(o -> player.equals(o.from) && o.seq > 0).count();
            return (online ? "Connected to the relay." : "Not connected to the relay" + (lastProblem == null ? "." : ": " + lastProblem + "."))
                    + " Your messages: " + waiting + " waiting to be sent, " + sent + " sent but not on the phone yet.";
        });
    }

    CompletableFuture<String> block(UUID player, String contact, boolean block) {
        return ask(() -> {
            Contact c = contacts.values().stream().filter(x -> x.name().equalsIgnoreCase(contact)).findFirst().orElse(null);
            if (c == null) return "This server has no contact " + contact;
            Set<Long> mine = saved.blocked.computeIfAbsent(player, k -> new HashSet<>());
            if (block) mine.add(c.id()); else mine.remove(c.id());
            save();
            return block ? c.name() + " can no longer write to you" : c.name() + " can write to you again";
        });
    }

    /** Asks a phone to become a contact, or accepts when it asked first. */
    CompletableFuture<String> add(String contact) {
        return ask(() -> {
            if (!online) return NO_RELAY;
            if (!contact.matches("[A-Za-z0-9_]{3,20}")) return "That is not a CraftPhone username";
            JsonObject found = null;
            for (JsonElement e : relay.call("GET", "/api/v1/users/search?q=" + contact, null).getAsJsonArray())
                if (e.getAsJsonObject().get("username").getAsString().equalsIgnoreCase(contact)) found = e.getAsJsonObject();
            if (found == null) return "There is no CraftPhone user " + contact + ", or they don't want to be found. They can add " + settings.name() + " on their phone instead";
            JsonObject b = new JsonObject();
            b.addProperty("userId", found.get("id").getAsLong());
            boolean accepted = relay.call("POST", "/api/v1/friends/requests", b).getAsJsonObject().get("accepted").getAsBoolean();
            if (accepted) refresh();
            return accepted ? contact + " is now a contact" : "Asked " + contact + ". They have to accept in the Friends app on their phone first";
        });
    }

    CompletableFuture<String> remove(String contact) {
        return ask(() -> {
            Contact c = contacts.values().stream().filter(x -> x.name().equalsIgnoreCase(contact)).findFirst().orElse(null);
            if (c == null) return "This server has no contact " + contact;
            if (!online) return NO_RELAY;
            relay.call("DELETE", "/api/v1/friends/" + c.id(), null);
            refresh();
            return c.name() + " is no longer a contact";
        });
    }

    // ---- helpers ----

    /** At most {@code limit} per minute for one sender. */
    private boolean tooMany(Object who, int limit, long now) {
        Deque<Long> times = recent.computeIfAbsent(who, k -> new ArrayDeque<>());
        while (!times.isEmpty() && times.getFirst() < now - MINUTE_MS) times.removeFirst();
        if (times.size() >= limit) return true;
        times.addLast(now);
        return false;
    }

    /** One line without formatting codes or invisible characters, so that no message can pass for another one. */
    static String clean(String text) {
        String t = text.replaceAll("\\u00a7.?", "").replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}&&[^\\u200d]]+", " ").strip();
        return t.length() <= MAX_SHOWN ? t : t.substring(0, MAX_SHOWN) + "... (shortened)";
    }

    private JsonElement reveal(JsonElement json) {
        try { return await(e2ee.reveal(json)); }
        catch (Exception e) { throw new ApiException(0, "encryption", "The messages could not be opened"); }
    }

    private static <T> T await(CompletableFuture<T> f) throws Exception { return f.get(60, TimeUnit.SECONDS); }

    private void save() {
        try { saved.save(file); }
        catch (IOException e) { throw new IllegalStateException("messages.json could not be saved", e); }
    }

    private void run(Runnable r) {
        try { thread.execute(() -> guarded(r)); }
        catch (RejectedExecutionException ignored) { } // the server is stopping; what matters is saved
    }

    private void guarded(Runnable r) {
        try { r.run(); }
        catch (ApiException e) { log.info("The relay did not answer as expected: {}", e.getMessage()); } // fetched again by the next refresh
        catch (RuntimeException e) { log.warn("Something went wrong while handling messages", e); }
    }

    private CompletableFuture<String> ask(java.util.function.Supplier<String> question) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try { return question.get(); }
                catch (ApiException e) { return e.getMessage(); }
            }, thread);
        } catch (RejectedExecutionException e) {
            return CompletableFuture.completedFuture("The server is stopping");
        }
    }

    private static Throwable unwrap(Throwable e) {
        while ((e instanceof ExecutionException || e instanceof java.util.concurrent.CompletionException) && e.getCause() != null) e = e.getCause();
        return e;
    }

    private static String reason(Throwable e) {
        Throwable c = unwrap(e);
        return c instanceof ApiException || c instanceof E2eeException ? c.getMessage() : c.getClass().getSimpleName();
    }

    @Override public void close() {
        online = false;
        thread.shutdownNow();
        relay.disconnect();
        if (e2ee != null) e2ee.close();
    }
}
