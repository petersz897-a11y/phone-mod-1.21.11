package dev.craftphone.e2ee;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.e2ee.DeviceData.Chat;
import dev.craftphone.e2ee.DeviceData.Pin;
import dev.craftphone.e2ee.DeviceData.State;
import dev.craftphone.e2ee.DeviceData.Text;
import dev.craftphone.net.ApiException;
import dev.craftphone.net.CredentialStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import java.util.function.LongConsumer;

/**
 * End-to-end encryption for one signed-in account on this device. The server orders and stores what this class sends,
 * but only ciphertext and public keys reach it. Everything runs on one own thread; the methods return futures that
 * complete there. There is no way to send plaintext: when encryption is not possible, these methods fail with a reason.
 */
public final class E2ee implements AutoCloseable {
    /** A blocking authenticated request; throws {@link ApiException} for errors. */
    public interface Http { JsonElement call(String method, String path, JsonObject body) throws Exception; }

    /** What the UI shows about a chat. {@code users}: who can read new messages. {@code problem}: why encryption does not work now, or null. */
    public record Info(boolean active, Set<Long> users, Set<Long> added, Set<Long> changed, Set<Long> verified, String problem) {}

    private interface Step<T> { T run() throws Exception; }

    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    private static final int TRIES = 8, PACKAGES = 20, LOW = 10, MAX_KEPT = 100, MAX_TEXT = 4000, MAX_CALL_KEYS = 4;
    static final String GROUP_PREFIX = "CraftPhone/";
    public static final Info UNKNOWN = new Info(false, Set.of(), Set.of(), Set.of(), Set.of(), null);

    private final long me;
    private final Path dir;
    private final CredentialStore store;
    final String target;
    private final Http http;
    private final LongConsumer onKeysChanged;
    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "PhoneOS-E2EE"); t.setDaemon(true); return t; });
    private final Map<Long, Chat> chats = new HashMap<>();
    private final Map<Long, Info> infos = new ConcurrentHashMap<>();
    private final Map<Long, Set<Long>> firstLists = new HashMap<>(), lists = new HashMap<>(); // the members this session showed for a chat: at first, and now
    private final Deque<CallKeys> recentCallKeys = new ArrayDeque<>(); // a signal sent just before a key change still opens
    private SecretFiles files;
    volatile State state;
    private boolean registered;
    private volatile String problem;

    /** @param onKeysChanged called with a conversation id, on the encryption thread, whenever its group keys changed */
    public E2ee(long me, Path dir, CredentialStore store, String target, Http http, LongConsumer onKeysChanged) {
        this.me = me; this.dir = dir; this.store = store; this.target = target; this.http = http; this.onKeysChanged = onKeysChanged;
    }

    private <T> CompletableFuture<T> run(Step<T> step) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try { return step.run(); }
                catch (RuntimeException e) { throw e; }
                catch (Exception e) { throw new E2eeException("Encryption failed", e); }
            }, thread);
        } catch (RejectedExecutionException e) {
            return CompletableFuture.failedFuture(new E2eeException("Signed out"));
        }
    }

    // ---- this device ----

    /** Loads or creates the device's keys and registers them. Call again after every reconnect. */
    public CompletableFuture<Void> start() { return run(() -> { registered = false; ready(); return null; }); }

    private SecretFiles files() { if (files == null) files = new SecretFiles(dir, store, target); return files; }

    /** Small encrypted files for the rest of the phone (unsent texts, the last list of chats). They also work without the server. */
    public CompletableFuture<Void> keep(String name, String json) { return run(() -> { files().write("app-" + name, json.getBytes(StandardCharsets.UTF_8)); return null; }); }

    public CompletableFuture<String> kept(String name) {
        return run(() -> {
            try { byte[] b = files().read("app-" + name); return b == null ? null : new String(b, StandardCharsets.UTF_8); }
            catch (E2eeException e) { if (files != null) files.setAside("app-" + name); throw e; }
        });
    }

    /** Removes this account's keys and messages from this computer for good. Nothing else works afterwards. */
    public CompletableFuture<Void> erase() { return run(() -> { files().erase(); return null; }); }

    /** Why encrypted chats and calls are off, or null. */
    public String problem() { return problem; }
    /** Something the user should know once (a new identity had to be made), or null. */
    public String notice() { State s = state; return s == null ? null : s.notice; }
    public CompletableFuture<Void> dismissNotice() { return run(() -> { state.notice = null; saveState(); return null; }); }

    MlsKeys.Device device() { return state.device; }

    private void ready() throws Exception {
        if (registered) return;
        try {
            files();
            if (state == null) loadState();
            register();
            registered = true;
            problem = null;
        } catch (ApiException e) {
            problem = e.status == 404 || e.status == 405 ? "This server does not support end-to-end encryption" : e.getMessage();
            throw e;
        } catch (E2eeException e) {
            problem = e.getMessage();
            throw e;
        } catch (RuntimeException | Error e) { // never silently without encryption
            problem = "End-to-end encryption failed on this device (" + e.getClass().getSimpleName() + ")";
            throw e;
        }
    }

    private void loadState() {
        State s = null;
        String notice = null;
        try { s = DeviceData.load(files, "state", State.class); }
        catch (E2eeException e) {
            LOG.warn("[PhoneOS] The encryption keys on this device are damaged; starting with new ones");
            files.setAside("state");
            notice = "The encryption keys on this device were damaged, so it got new ones. Your contacts will see that your safety number changed.";
        }
        if (s == null || s.device == null || s.device.userId() != me) {
            s = new State();
            s.device = MlsKeys.newDevice(me, UUID.randomUUID().toString());
            s.lastResort = MlsKeys.newPackage(s.device);
            s.notice = notice;
            DeviceData.save(files, "state", s);
        }
        state = s;
    }

    private void saveState() { DeviceData.save(files, "state", state); }

    private void register() throws Exception {
        if (put(List.of()) >= LOW) return;
        List<MlsKeys.Package> fresh = new ArrayList<>();
        for (int i = 0; i < PACKAGES; i++) fresh.add(MlsKeys.newPackage(state.device));
        state.packages.addAll(fresh);
        while (state.packages.size() > MAX_KEPT) state.packages.remove(0);
        saveState(); // before anyone can use them
        put(fresh);
    }

    private int put(List<MlsKeys.Package> packages) throws Exception {
        JsonObject b = new JsonObject();
        b.addProperty("deviceId", state.device.deviceId());
        b.addProperty("signatureKey", b64(state.device.signaturePublic()));
        b.addProperty("lastResort", b64(state.lastResort.publicBytes()));
        JsonArray a = new JsonArray();
        packages.forEach(p -> a.add(b64(p.publicBytes())));
        b.add("keyPackages", a);
        return http.call("PUT", "/api/v1/e2ee/device", b).getAsJsonObject().get("keyPackages").getAsInt();
    }

    // ---- following the server's log ----

    private Chat chat(long conv) {
        return chats.computeIfAbsent(conv, k -> {
            Chat c = null;
            try { c = DeviceData.load(files, "chat-" + conv, Chat.class); }
            catch (E2eeException e) {
                LOG.warn("[PhoneOS] The saved messages of chat {} are damaged and were set aside", conv);
                files.setAside("chat-" + conv);
            }
            if (c == null) c = new Chat();
            c.id = conv;
            if (state.device.deviceId().equals(c.device)) {
                try { if (c.group != null) c.live = MlsGroup.restore(c.group); }
                catch (E2eeException e) { LOG.warn("[PhoneOS] The saved keys of chat {} are damaged; they will be replaced", conv); }
            } else {
                c.device = state.device.deviceId();
                c.group = c.pendingGroup = null;
            }
            return c;
        });
    }

    private void save(Chat c) {
        c.group = c.live == null ? null : c.live.save();
        DeviceData.save(files, "chat-" + c.id, c);
    }

    private static String position(Chat c) { return c.live == null ? "" : c.generation + ":" + c.live.epoch(); }

    /** Catches up with everything that happened in a conversation. Returns the server's latest answer. */
    private JsonObject sync(Chat c) throws Exception {
        String before = position(c);
        try { return follow(c); }
        finally { // also when the connection breaks halfway: a call must not go on with keys that someone else has
            if (!position(c).equals(before)) onKeysChanged.accept(c.id);
            remember(c, null);
        }
    }

    private JsonObject follow(Chat c) throws Exception {
        JsonObject s;
        while (true) {
            s = http.call("GET", "/api/v1/e2ee/conversations/" + c.id + "?after=" + c.cursor, null).getAsJsonObject();
            if (c.cursorAt != 0 && !(has(s, "afterAt") && s.get("afterAt").getAsLong() == c.cursorAt)) {
                // The server was reset or restored: its message numbers now mean something else, so old texts must not be shown under them.
                LOG.warn("[PhoneOS] Chat {}: the server's history changed; the local copy was set aside", c.id);
                files.setAside("chat-" + c.id);
                c.reset();
                state.notice = "The server's record of a chat was replaced, so its earlier encrypted messages can't be shown any more. This happens when a server is restored from a backup.";
                saveState();
                continue;
            }
            if (c.live == null && has(s, "since") && s.get("since").getAsLong() - 1 > c.cursor) {
                c.cursor = s.get("since").getAsLong() - 1; // what came before we were added is not for us
                c.cursorAt = 0;
                continue;
            }
            JsonArray entries = s.getAsJsonArray("entries");
            for (JsonElement e : entries) {
                process(c, e.getAsJsonObject());
                advance(c, e.getAsJsonObject());
            }
            if (!entries.isEmpty()) save(c);
            if (!s.get("more").getAsBoolean()) break;
        }
        long generation = s.get("generation").getAsLong(), epoch = s.get("epoch").getAsLong();
        if (c.live != null && (c.generation < generation || c.generation == generation && c.live.epoch() < epoch)) c.live = null; // lost track: a new group is made
        return s;
    }

    /** The only way a chat gets another group: the keys in it are checked before anything is read, written or saved with it. */
    private void adopt(Chat c, MlsGroup g, long generation) {
        c.live = g;
        c.generation = generation;
        if (g == null) return;
        guard(c);
        notePins(g);
        Set<Long> before = c.people;
        c.people = new HashSet<>();
        g.members().forEach(m -> c.people.add(m.userId()));
        if (c.expected == null && !before.isEmpty()) for (long u : c.people) if (!before.contains(u)) c.strangers.add(u); // no member list seen yet: go by who was there
    }

    /** The user looked at these people and agrees. Whoever is gone again is a stranger the next time too. */
    public CompletableFuture<Void> acceptPeople(long conv, Set<Long> seen) {
        return run(() -> {
            ready();
            Chat c = chat(conv);
            if (c.expected == null) c.expected = new HashSet<>(Set.of(me));
            for (long u : seen) if (c.people.contains(u)) c.expected.add(u);
            c.strangers.removeAll(seen);
            c.unlisted.removeAll(seen);
            if (lists.containsKey(conv)) lists.get(conv).addAll(seen); // it may be older than the change; the next one counts again
            save(c);
            remember(c, null);
            return null;
        });
    }

    private static void advance(Chat c, JsonObject entry) {
        c.cursor = entry.get("id").getAsLong();
        c.cursorAt = entry.get("at").getAsLong();
    }

    private void process(Chat c, JsonObject e) {
        long generation = e.get("generation").getAsLong(), epoch = e.get("epoch").getAsLong();
        switch (e.get("kind").getAsString()) {
            case "welcome", "commit" -> {
                boolean ours = state.device.deviceId().equals(e.get("deviceId").getAsString()) && c.pendingGroup != null
                        && c.pendingGeneration == generation && c.pendingEpoch == epoch;
                MlsGroup next = ours ? MlsGroup.restore(c.pendingGroup) : follow(c, e, generation, epoch);
                adopt(c, next, generation);
                c.pendingGroup = null;
            }
            case "message", "edit" -> readMessage(c, e, generation, epoch);
            default -> { } // from a newer version
        }
    }

    /** The group after someone else's change, or null when this device is not (or no longer) part of it. */
    private MlsGroup follow(Chat c, JsonObject e, long generation, long epoch) {
        if (c.live != null && c.generation == generation && c.live.epoch() == epoch - 1 && has(e, "data")) {
            try { return c.live.apply(bytes(e, "data")); }
            catch (E2eeException x) { LOG.info("[PhoneOS] Chat {}: not part of key change {}: {}", c.id, epoch, x.getMessage()); }
        }
        if (!has(e, "welcome")) return null;
        try {
            byte[] welcome = bytes(e, "welcome");
            List<MlsKeys.Package> mine = new ArrayList<>(state.packages);
            mine.add(state.lastResort);
            MlsKeys.Package p = MlsGroup.packageFor(welcome, mine);
            if (p == null) return null;
            MlsGroup g = MlsGroup.join(welcome, state.device, p);
            if (g.epoch() != epoch || !new String(g.id(), StandardCharsets.UTF_8).startsWith(GROUP_PREFIX + c.id + "/")) throw new E2eeException("The invitation is for another chat");
            // The group and the log position are saved together before the one-time key goes: a crash can't leave us with neither.
            adopt(c, g, generation);
            advance(c, e);
            save(c);
            if (state.packages.remove(p)) saveState();
            return g;
        } catch (E2eeException x) {
            LOG.warn("[PhoneOS] Chat {}: could not join the encrypted group: {}", c.id, x.getMessage());
            return null;
        }
    }

    private void readMessage(Chat c, JsonObject e, long generation, long epoch) {
        long message = e.get("messageId").getAsLong();
        String clientId = e.get("clientId").getAsString(), kind = e.get("kind").getAsString();
        if (state.device.deviceId().equals(e.get("deviceId").getAsString())) { // our own can't be decrypted, but we know what we sent
            Text sent = c.outbox.remove(clientId);
            if (sent != null) c.texts.put(message, sent);
            return;
        }
        if (c.live == null || c.generation != generation || c.live.epoch() != epoch) return;
        try {
            boolean edit = kind.equals("edit");
            Text before = c.texts.get(message);
            Long replyTo = edit ? before == null ? null : before.replyTo() : has(e, "replyToId") ? (Long) e.get("replyToId").getAsLong() : null;
            byte[] context = edit ? editContext(c.id, message, clientId) : messageContext(c.id, clientId, replyTo);
            MlsGroup.Opened o = c.live.decrypt(bytes(e, "data"), context);
            if (o.sender().userId() != e.get("senderId").getAsLong()) throw new E2eeException("The server named another sender");
            if (before != null && (!edit || before.from() != o.sender().userId())) throw new E2eeException("It would replace someone's message");
            c.texts.put(message, new Text(o.sender().userId(), replyTo, new String(o.data(), StandardCharsets.UTF_8), accepted(c.live, o.sender()) ? null : b64(o.sender().signatureKey())));
        } catch (E2eeException x) {
            LOG.warn("[PhoneOS] Message {} could not be decrypted: {}", message, x.getMessage());
        }
    }

    static byte[] messageContext(long conv, String clientId, Long replyTo) { return ("message|" + conv + "|" + clientId + "|" + (replyTo == null ? "" : replyTo)).getBytes(StandardCharsets.UTF_8); }
    private static byte[] editContext(long conv, long message, String clientId) { return ("edit|" + conv + "|" + message + "|" + clientId).getBytes(StandardCharsets.UTF_8); }

    // ---- keeping the group equal to the conversation's devices ----

    /** Brings the group up to date and makes sure it is safe to send. */
    private Chat ensure(long conv) throws Exception {
        ready();
        Chat c = chat(conv);
        try {
            Set<String> refused = new HashSet<>();
            for (int i = 0; i < TRIES; i++) {
                if (reconcile(c, sync(c), refused, true)) continue;
                if (c.live == null || c.live.members().stream().allMatch(m -> m.userId() == me))
                    throw new E2eeException("The others have not set up encryption yet. They need to open an up-to-date PhoneOS once");
                requireTrusted(c);
                remember(c, null);
                return c;
            }
            throw new E2eeException("The group is changing too quickly. Try again");
        } catch (E2eeException e) {
            remember(c, e.getMessage());
            throw e;
        }
    }

    /** Adds missing and removes departed devices. Returns true when something was tried, so the log must be read again. */
    private boolean reconcile(Chat c, JsonObject server, Set<String> refused, boolean add) throws Exception {
        Map<String, JsonObject> active = new HashMap<>();
        for (JsonElement d : server.getAsJsonArray("devices")) active.put(d.getAsJsonObject().get("id").getAsString(), d.getAsJsonObject());
        List<MlsGroup.Member> members = c.live == null ? List.of() : c.live.members();
        // A leaf with another key than the device registered was smuggled in by a member under a false name: it goes too.
        List<Integer> gone = members.stream().filter(m -> m.leaf() != c.live.myLeaf() && !registered(active.get(m.deviceId()), m.userId(), m.signatureKey())).map(MlsGroup.Member::leaf).toList();
        Set<String> missing = new HashSet<>(active.keySet());
        members.stream().filter(m -> !gone.contains(m.leaf())).forEach(m -> missing.remove(m.deviceId()));
        missing.remove(state.device.deviceId());
        missing.removeAll(refused);
        List<byte[]> packages = add && !missing.isEmpty() ? claim(c, missing, active, refused) : List.of();
        if (packages.isEmpty() && (gone.isEmpty() || c.live == null)) return false;

        boolean fresh = c.live == null;
        MlsGroup base = fresh ? MlsGroup.create((GROUP_PREFIX + c.id + "/" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8), state.device) : c.live;
        MlsGroup.Commit commit = base.commit(packages, gone);
        long generation = server.get("generation").getAsLong();
        if (!fresh && c.generation != generation) return true;
        c.pendingGroup = commit.next().save();
        c.pendingGeneration = fresh ? generation + 1 : generation;
        c.pendingEpoch = commit.next().epoch();
        save(c); // before it is sent: if the answer gets lost we must still be able to follow our own change
        JsonObject b = new JsonObject();
        b.addProperty("generation", generation);
        b.addProperty("epoch", base.epoch());
        if (!fresh) b.addProperty("commit", b64(commit.message()));
        if (commit.welcome() != null) b.addProperty("welcome", b64(commit.welcome()));
        JsonArray roster = new JsonArray();
        commit.next().members().forEach(m -> roster.add(m.deviceId()));
        b.add("devices", roster);
        try { http.call("POST", "/api/v1/e2ee/conversations/" + c.id + "/commits", b); }
        catch (ApiException e) { if (e.status != 409) throw e; } // someone was faster: their change is in the log
        return true;
    }

    private static boolean registered(JsonObject device, long user, byte[] key) {
        return device != null && device.get("userId").getAsLong() == user && device.get("signatureKey").getAsString().equals(b64(key));
    }

    /** Key packages for new devices, checked against what the server says about them. */
    private List<byte[]> claim(Chat c, Set<String> devices, Map<String, JsonObject> active, Set<String> refused) throws Exception {
        JsonObject b = new JsonObject();
        JsonArray ids = new JsonArray();
        devices.forEach(ids::add);
        b.add("devices", ids);
        List<byte[]> out = new ArrayList<>();
        refused.addAll(devices); // asked once per attempt, whatever comes back
        for (JsonElement e : http.call("POST", "/api/v1/e2ee/conversations/" + c.id + "/key-packages", b).getAsJsonArray()) {
            JsonObject o = e.getAsJsonObject();
            String id = o.get("deviceId").getAsString();
            try {
                byte[] kp = bytes(o, "keyPackage");
                MlsKeys.Claim k = MlsKeys.parse(kp);
                if (!devices.contains(id) || !k.deviceId().equals(id) || !registered(active.get(id), k.userId(), k.signatureKey()))
                    throw new E2eeException("The keys belong to another device");
                out.add(kp);
            } catch (E2eeException x) {
                LOG.warn("[PhoneOS] Chat {}: a device was left out: {}", c.id, x.getMessage());
            }
        }
        // A lost race means these devices are still missing, so allow another try for the usable ones.
        if (!out.isEmpty()) out.forEach(kp -> refused.remove(MlsKeys.parse(kp).deviceId()));
        return out;
    }

    /** Accepts the first keys ever seen of a person; any other unknown key is something the user has to see. */
    private void notePins(MlsGroup g) {
        boolean save = false;
        Set<Long> known = new HashSet<>(state.pins.keySet());
        known.add(me); // on my own account nothing but this device goes without saying
        for (MlsGroup.Member m : g.members()) {
            if (accepted(g, m)) continue;
            Pin p = state.pins.computeIfAbsent(m.userId(), k -> new Pin());
            if (!known.contains(m.userId())) p.keys.add(b64(m.signatureKey()));
            else if (p.changed) continue;
            else p.changed = true;
            save = true;
        }
        if (save) saveState();
    }

    private boolean accepted(MlsGroup g, MlsGroup.Member m) {
        Pin p = state.pins.get(m.userId());
        return m.leaf() == g.myLeaf() || p != null && p.keys.contains(b64(m.signatureKey()));
    }

    /** People whose keys the user should look at: the ones in this chat, and any that showed up elsewhere since. */
    private Set<Long> changed(Chat c) {
        Set<Long> out = new HashSet<>();
        for (long u : c.people) if (state.pins.containsKey(u) && state.pins.get(u).changed) out.add(u);
        if (c.live != null) for (MlsGroup.Member m : c.live.members()) if (!accepted(c.live, m)) out.add(m.userId());
        return out;
    }

    private void requireTrusted(Chat c) {
        for (long u : changed(c)) {
            Pin p = state.pins.get(u);
            if (p != null && p.verified) throw new E2eeException("The safety number of someone you verified has changed. Check it before you go on");
        }
        if (c.guarded && !added(c).isEmpty()) throw new E2eeException("Someone was added to this chat. Check who it is before you go on");
    }

    private void guard(Chat c) { c.guarded |= c.people.stream().anyMatch(u -> state.pins.containsKey(u) && state.pins.get(u).verified); }

    private static Set<Long> added(Chat c) {
        Set<Long> out = new HashSet<>(c.strangers);
        out.addAll(c.unlisted);
        return out;
    }

    /** The members the phone shows for its chats. Whoever has keys and is not on the list, or came later, is pointed out. */
    private void shown(JsonElement json) {
        if (json.isJsonArray()) { json.getAsJsonArray().forEach(this::shown); return; }
        if (!json.isJsonObject() || !has(json.getAsJsonObject(), "members") || !has(json.getAsJsonObject(), "id")) return;
        long conv = json.getAsJsonObject().get("id").getAsLong();
        Set<Long> members = new HashSet<>(Set.of(me));
        for (JsonElement m : json.getAsJsonObject().getAsJsonArray("members")) members.add(m.getAsJsonObject().get("id").getAsLong());
        if (members.size() > 2 && has(json.getAsJsonObject(), "type") && json.getAsJsonObject().get("type").getAsString().equals("direct")) members.retainAll(Set.of(me)); // no such chat: check everybody
        firstLists.putIfAbsent(conv, members);
        lists.put(conv, members);
        if (chats.containsKey(conv)) remember(chats.get(conv), peek(conv).problem());
    }

    /** Finds people with keys to this chat whom the user has not seen in it. The server names the members, so it could slip somebody in. */
    private void noteStrangers(Chat c) {
        String before = c.expected + "" + c.strangers + c.unlisted + c.guarded;
        guard(c);
        if (c.expected == null && firstLists.containsKey(c.id)) c.expected = new HashSet<>(firstLists.get(c.id));
        if (c.expected != null) {
            Set<Long> now = lists.get(c.id);
            if (now != null) {
                for (long u : List.copyOf(c.unlisted)) if (now.contains(u)) { c.unlisted.remove(u); c.expected.add(u); }
                for (long u : List.copyOf(c.expected)) if (!now.contains(u)) { c.expected.remove(u); c.unlisted.add(u); }
            }
            c.unlisted.retainAll(c.people); // really gone: coming back is a new event
            for (long u : c.people) if (!c.expected.contains(u) && !c.unlisted.contains(u)) c.strangers.add(u);
        }
        if (!before.equals(c.expected + "" + c.strangers + c.unlisted + c.guarded)) save(c);
    }

    private void remember(Chat c, String why) {
        noteStrangers(c);
        Set<Long> users = new HashSet<>(), changed = changed(c), verified = new HashSet<>();
        if (c.live != null) for (MlsGroup.Member m : c.live.members()) users.add(m.userId());
        for (long u : users) {
            Pin p = state.pins.get(u);
            if (p != null && p.verified) verified.add(u);
        }
        infos.put(c.id, new Info(c.live != null, Set.copyOf(users), Set.copyOf(added(c)), Set.copyOf(changed), Set.copyOf(verified), why));
    }

    // ---- messages ----

    /** Sets up encryption for a chat the user opened, so problems show before they write. */
    public CompletableFuture<Info> prepare(long conv) { return run(() -> { ensure(conv); return peek(conv); }); }

    /** The last known encryption state; never blocks. */
    public Info peek(long conv) { return infos.getOrDefault(conv, UNKNOWN); }

    public CompletableFuture<Info> info(long conv) { return run(() -> { ready(); sync(chat(conv)); return peek(conv); }); }

    /** Encrypts and sends. The result is the stored message with its text filled in. */
    public CompletableFuture<JsonObject> send(long conv, String clientId, String text, Long replyTo) {
        return run(() -> submit(conv, clientId, text, "POST", "/api/v1/conversations/" + conv + "/messages", messageContext(conv, clientId, replyTo), replyTo));
    }

    public CompletableFuture<JsonObject> edit(long conv, long message, String text) {
        String clientId = UUID.randomUUID().toString();
        return run(() -> {
            ready();
            Text before = chat(conv).texts.get(message);
            return submit(conv, clientId, text, "PATCH", "/api/v1/messages/" + message, editContext(conv, message, clientId), before == null ? null : before.replyTo());
        });
    }

    private JsonObject submit(long conv, String clientId, String text, String method, String path, byte[] context, Long replyTo) throws Exception {
        if (text.length() > MAX_TEXT) throw new E2eeException("Messages are limited to " + MAX_TEXT + " characters");
        for (int i = 0; i < TRIES; i++) {
            Chat c = ensure(conv);
            JsonObject cipher = new JsonObject();
            cipher.addProperty("generation", c.generation);
            cipher.addProperty("epoch", c.live.epoch());
            cipher.addProperty("data", b64(c.live.encrypt(text.getBytes(StandardCharsets.UTF_8), context)));
            Text mine = new Text(me, replyTo, text, null);
            c.outbox.put(clientId, mine);
            save(c); // before it is sent: this message key must never be used again
            JsonObject b = new JsonObject();
            b.addProperty("clientId", clientId);
            b.add("e2ee", cipher);
            if (replyTo != null && method.equals("POST")) b.addProperty("replyToId", replyTo);
            try {
                JsonObject m = http.call(method, path, b).getAsJsonObject();
                c.outbox.remove(clientId);
                c.texts.put(m.get("id").getAsLong(), mine);
                save(c);
                fill(m);
                return m;
            } catch (ApiException e) {
                if (e.code.equals("stale_epoch") || e.code.equals("members_changed")) continue;
                if (e.status != 0) { c.outbox.remove(clientId); save(c); } // with no answer it may still have been stored
                throw e;
            }
        }
        throw new E2eeException("The group is changing too quickly. Try again");
    }

    /**
     * Fills in the text of encrypted messages: one message, a conversation (its last message) or a list of either.
     * Ones this device cannot read get {@code unreadable}. Always completes normally.
     */
    public CompletableFuture<JsonElement> reveal(JsonElement json) {
        return run(() -> {
            shown(json);
            List<JsonObject> messages = new ArrayList<>();
            collect(json, messages);
            for (JsonObject m : messages) {
                try { if (isTrue(m, "encrypted")) { ready(); catchUp(m); } }
                catch (Exception e) { LOG.info("[PhoneOS] Encrypted messages are not available: {}", e instanceof E2eeException || e instanceof ApiException ? e.getMessage() : e.getClass().getSimpleName()); }
                fill(m);
            }
            return json;
        }).exceptionally(e -> json);
    }

    private static void collect(JsonElement e, List<JsonObject> out) {
        if (e.isJsonArray()) e.getAsJsonArray().forEach(x -> collect(x, out));
        else if (e.isJsonObject() && e.getAsJsonObject().has("conversationId")) out.add(e.getAsJsonObject());
        else if (e.isJsonObject() && e.getAsJsonObject().has("lastMessage")) collect(e.getAsJsonObject().get("lastMessage"), out);
    }

    private void catchUp(JsonObject m) throws Exception {
        Chat c = chat(m.get("conversationId").getAsLong());
        long id = m.get("id").getAsLong(), edited = has(m, "editedAt") ? m.get("editedAt").getAsLong() : 0;
        if ((c.texts.containsKey(id) || id <= c.checked) && edited <= c.checkedEdit) return;
        sync(c);
        c.checked = Math.max(c.checked, id);
        c.checkedEdit = Math.max(c.checkedEdit, edited);
    }

    private void fill(JsonObject m) {
        Chat c = state == null || files == null ? new Chat() : chat(m.get("conversationId").getAsLong());
        long id = m.get("id").getAsLong();
        if (isTrue(m, "deleted")) {
            if (c.texts.remove(id) != null) save(c); // deleted for everyone also means here
        } else if (isTrue(m, "encrypted")) {
            Text t = c.texts.get(id);
            if (t != null && has(m, "sender") && m.getAsJsonObject("sender").get("id").getAsLong() != t.from()) {
                LOG.warn("[PhoneOS] The server named another sender for message {}", id);
                t = null;
            }
            m.addProperty("body", t != null ? t.text() : "This message can't be read on this device");
            Pin p = t == null ? null : state.pins.get(t.from());
            if (t == null) m.addProperty("unreadable", true);
            else if (t.unknownKey() != null && (p == null || !p.keys.contains(t.unknownKey()))) m.addProperty("unknownKey", true);
            if (t != null && has(m, "replyTo") && !Long.valueOf(m.getAsJsonObject("replyTo").get("id").getAsLong()).equals(t.replyTo())) m.remove("replyTo");
        }
        if (has(m, "replyTo")) {
            JsonObject r = m.getAsJsonObject("replyTo");
            Text quoted = c.texts.get(r.get("id").getAsLong());
            if (quoted != null) r.addProperty("body", quoted.text());
            else if (r.get("body").getAsString().isEmpty()) r.addProperty("body", "Encrypted message");
            else if (isTrue(m, "encrypted")) r.addProperty("body", "(not encrypted) " + r.get("body").getAsString()); // from before the encryption, or made up by the server
        }
    }

    /** The server said members or keys changed: follow, and take the keys away from anyone who left right now. */
    public CompletableFuture<Void> changed(long conv) {
        return run(() -> {
            ready();
            Chat c = chat(conv);
            for (int i = 0; i < TRIES && reconcile(c, sync(c), new HashSet<>(), false); i++) { }
            return null;
        });
    }

    // ---- trust ----

    /** The number both people compare. It covers every device of both in this chat. */
    public CompletableFuture<String> safetyNumber(long conv, long user) { return run(() -> number(ensureGroup(conv), user)); }

    private Chat ensureGroup(long conv) throws Exception {
        ready();
        Chat c = chat(conv);
        sync(c);
        if (c.live == null) ensure(conv);
        return c;
    }

    private String number(Chat c, long user) {
        List<byte[]> mine = keys(c, me), theirs = keys(c, user);
        if (theirs.isEmpty()) throw new E2eeException("This contact has not set up encryption yet");
        return SafetyNumber.of(me, mine, user, theirs);
    }

    private static List<byte[]> keys(Chat c, long user) { return c.live.members().stream().filter(m -> m.userId() == user).map(MlsGroup.Member::signatureKey).toList(); }

    /** Marks a contact as verified, but only for the number the user really compared. */
    public CompletableFuture<Void> verify(long conv, long user, String number) {
        return run(() -> {
            Chat c = ensureGroup(conv);
            if (!number(c, user).equals(number)) throw new E2eeException("The safety number changed while you were comparing it");
            Pin p = state.pins.computeIfAbsent(user, k -> new Pin());
            p.keys = new HashSet<>(); // only what was compared: other keys of theirs in other chats need a look there
            keys(c, user).forEach(k -> p.keys.add(b64(k)));
            p.verified = true;
            p.changed = false;
            saveState();
            remember(c, null);
            return null;
        });
    }

    /** The user saw that a contact's keys changed and goes on without comparing; they are no longer verified. */
    public CompletableFuture<Void> accept(long conv, long user) {
        return run(() -> {
            ready();
            accept(chat(conv), user);
            return null;
        });
    }

    private void accept(Chat c, long user) {
        Pin p = state.pins.computeIfAbsent(user, k -> new Pin());
        if (c.live != null) keys(c, user).forEach(k -> p.keys.add(b64(k)));
        p.changed = p.verified = false;
        saveState();
        remember(c, null);
    }

    /** After signing out this account's other devices: believes it only once they are out of the group. */
    public CompletableFuture<Void> confirmOthersGone(long conv) {
        return changed(conv).thenCompose(x -> run(() -> {
            Chat c = chat(conv);
            if (c.live == null) throw new E2eeException("The keys of this chat are being changed. Try again in a moment");
            if (c.live.members().stream().anyMatch(m -> m.userId() == me && m.leaf() != c.live.myLeaf()))
                throw new E2eeException("The server still lists another device on your account. Don't write here until that is solved");
            accept(c, me);
            return null;
        }));
    }

    // ---- calls ----

    /** The current keys for a call in this conversation. Ask again when the keys changed. */
    public CompletableFuture<CallKeys> callKeys(long conv, long callId) {
        return run(() -> { Chat c = ensure(conv); return remembered(c, callId); });
    }

    private CallKeys remembered(Chat c, long callId) {
        requireTrusted(c);
        CallKeys known = current(c, callId);
        if (known != null) return known;
        CallKeys k = new CallKeys(c.live, c.generation, String.valueOf(callId));
        recentCallKeys.addFirst(k);
        if (recentCallKeys.size() > MAX_CALL_KEYS) recentCallKeys.removeLast();
        return k;
    }

    private CallKeys current(Chat c, long callId) {
        String group = new String(c.live.id(), StandardCharsets.UTF_8);
        return recentCallKeys.stream().filter(k -> k.callId.equals(String.valueOf(callId)) && k.group.equals(group) && k.epoch == c.live.epoch()).findFirst().orElse(null);
    }

    /** Encrypts and signs a video signal. It carries the WebRTC fingerprints, so this is what makes the video end-to-end. */
    public CompletableFuture<String> sealSignal(long conv, long callId, long to, String kind, String payload) {
        return run(() -> {
            ready();
            Chat c = chat(conv);
            if (c.live == null || current(c, callId) == null) ensure(conv); // otherwise the group was checked when these keys were made
            return remembered(c, callId).sealSignal(state.device, to, kind, payload);
        });
    }

    /** Opens a video signal; fails unless a current member really made it for this device's user and this call. */
    public CompletableFuture<String> openSignal(long conv, long callId, long from, String kind, String sealed) {
        return run(() -> {
            ready();
            Chat c = chat(conv);
            CallKeys k = madeWith(sealed, conv, callId);
            if (k == null) {
                sync(c); // made with keys from a change we have not seen yet
                if (c.live != null) remembered(c, callId);
                k = madeWith(sealed, conv, callId);
            }
            requireTrusted(c);
            MlsGroup.Member signer = k == null ? null : k.signer(sealed);
            // Older keys still open, but only for a device that is in the chat now.
            if (signer == null || c.live == null || c.live.members().stream().noneMatch(m -> m.userId() == from && java.util.Arrays.equals(m.signatureKey(), signer.signatureKey()))) throw new E2eeException("The call signal was not made with this chat's keys");
            return k.openSignal(from, me, kind, sealed);
        });
    }

    private CallKeys madeWith(String sealed, long conv, long callId) {
        return recentCallKeys.stream().filter(k -> k.callId.equals(String.valueOf(callId)) && k.group.startsWith(GROUP_PREFIX + conv + "/") && CallKeys.madeWith(sealed, k.generation, k.epoch)).findFirst().orElse(null);
    }

    // ---- end ----

    /** Signing out: stops after the current step without waiting for it. The encrypted history stays for the next sign-in. */
    @Override public void close() {
        if (thread.isShutdown()) return;
        thread.execute(() -> { if (files != null) files.close(); });
        thread.shutdown();
    }

    private static String b64(byte[] b) { return Base64.getEncoder().encodeToString(b); }
    private static boolean has(JsonObject o, String key) { return o.has(key) && !o.get(key).isJsonNull(); }
    private static boolean isTrue(JsonObject o, String key) { return has(o, key) && o.get(key).getAsBoolean(); }

    private static byte[] bytes(JsonObject o, String key) {
        try { return Base64.getDecoder().decode(o.get(key).getAsString()); }
        catch (IllegalArgumentException e) { throw new E2eeException("The server sent unreadable data"); }
    }
}
