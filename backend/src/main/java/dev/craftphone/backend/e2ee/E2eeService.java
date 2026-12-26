package dev.craftphone.backend.e2ee;

import dev.craftphone.backend.common.ApiException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Delivery service for end-to-end encryption (MLS, RFC 9420): public key packages and an ordered log of opaque
 * messages per conversation. It cannot read them. What it guarantees: a key package is handed out once, an epoch has
 * exactly one commit, and nothing is accepted under keys that someone who left still has.
 */
@Service
public class E2eeService {
    /** An encrypted message body: ciphertext and the group keys it was made with. */
    public record Cipher(long generation, long epoch, String data) {}
    public record Device(String id, long userId, String signatureKey) {}
    private record Group(long generation, long epoch) {}

    static final int MAX_KEY_PACKAGES = 100, PAGE = 50, PAGE_CHARS = 500_000;
    private static final String ACTIVE = "FROM e2ee_devices d JOIN sessions s ON s.id = d.session_id JOIN conversation_members m ON m.user_id = d.user_id "
            + "WHERE m.conversation_id = ? AND s.revoked = FALSE AND s.refresh_expires > ?";
    private final JdbcClient db;

    public E2eeService(JdbcClient db) { this.db = db; }

    // ---- devices ----

    /** Registers this session's device (or tops up its key packages) and returns how many one-time packages are left. */
    @Transactional
    public int register(long uid, long sid, String deviceId, String signatureKey, String lastResort, List<String> packages) {
        db.sql("DELETE FROM e2ee_devices WHERE session_id = ? AND id <> ?").params(sid, deviceId).update();
        // The key is part of the condition: a device id can never move to another account or key.
        int known = db.sql("UPDATE e2ee_devices SET session_id = ?, last_resort = ? WHERE id = ? AND user_id = ? AND signature_key = ?")
                .params(sid, lastResort, deviceId, uid, signatureKey).update();
        if (known == 0) {
            if (db.sql("SELECT COUNT(*) FROM e2ee_devices WHERE id = ?").param(deviceId).query(Long.class).single() > 0)
                throw ApiException.conflict("device_taken", "This device is registered with other keys");
            db.sql("INSERT INTO e2ee_devices (id, user_id, session_id, signature_key, last_resort, created_at) VALUES (?, ?, ?, ?, ?, ?)")
                    .params(deviceId, uid, sid, signatureKey, lastResort, System.currentTimeMillis()).update();
        }
        int have = packagesLeft(deviceId);
        for (String p : packages.subList(0, Math.min(packages.size(), Math.max(0, MAX_KEY_PACKAGES - have))))
            db.sql("INSERT INTO e2ee_key_packages (device_id, data) VALUES (?, ?)").params(deviceId, p).update();
        return packagesLeft(deviceId);
    }

    private int packagesLeft(String deviceId) {
        return db.sql("SELECT COUNT(*) FROM e2ee_key_packages WHERE device_id = ?").param(deviceId).query(Integer.class).single();
    }

    private String deviceOf(long sid) {
        return db.sql("SELECT id FROM e2ee_devices WHERE session_id = ?").param(sid).query(String.class).optional()
                .orElseThrow(() -> ApiException.conflict("no_device", "This session has no encryption keys yet"));
    }

    private void requireMember(long conv, long uid) {
        if (db.sql("SELECT COUNT(*) FROM conversation_members WHERE conversation_id = ? AND user_id = ?").params(conv, uid).query(Long.class).single() == 0)
            throw ApiException.notFound("Conversation");
    }

    private List<Device> activeDevices(long conv) {
        return db.sql("SELECT d.id, d.user_id, d.signature_key " + ACTIVE + " ORDER BY d.user_id, d.id").params(conv, System.currentTimeMillis())
                .query((r, i) -> new Device(r.getString(1), r.getLong(2), r.getString(3))).list();
    }

    /** One key package per requested device of the conversation's members. */
    public List<Map<String, Object>> claim(long uid, long conv, Set<String> deviceIds) {
        requireMember(conv, uid);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Device d : activeDevices(conv)) if (deviceIds.contains(d.id())) out.add(Map.of("deviceId", d.id(), "userId", d.userId(), "keyPackage", claimOne(d.id())));
        return out;
    }

    private String claimOne(String deviceId) {
        while (true) {
            var next = db.sql("SELECT id, data FROM e2ee_key_packages WHERE device_id = ? ORDER BY id LIMIT 1").param(deviceId)
                    .query((r, i) -> Map.entry(r.getLong(1), r.getString(2))).optional();
            if (next.isEmpty()) return db.sql("SELECT last_resort FROM e2ee_devices WHERE id = ?").param(deviceId).query(String.class).single();
            // Only the caller whose delete hits the row gets the package; the others try the next one.
            if (db.sql("DELETE FROM e2ee_key_packages WHERE id = ?").param(next.get().getKey()).update() == 1) return next.get().getValue();
        }
    }

    // ---- the ordered log ----

    private Optional<Group> group(long conv) {
        return db.sql("SELECT generation, epoch FROM e2ee_groups WHERE conversation_id = ?").param(conv).query((r, i) -> new Group(r.getLong(1), r.getLong(2))).optional();
    }

    /** Everything a device needs to catch up: the group's position, the members' devices and the log after an entry. */
    public Map<String, Object> state(long uid, long sid, long conv, long after) {
        requireMember(conv, uid);
        // Devices save an entry before they ask for the next one, so this one has everything up to there.
        db.sql("UPDATE e2ee_group_devices SET seen_entry = ? WHERE conversation_id = ? AND seen_entry < ? AND device_id IN (SELECT id FROM e2ee_devices WHERE session_id = ?)")
                .params(after, conv, after, sid).update();
        Group g = group(conv).orElse(new Group(0, 0));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generation", g.generation());
        out.put("epoch", g.epoch());
        out.put("devices", activeDevices(conv));
        out.put("since", db.sql("SELECT g.since_entry FROM e2ee_group_devices g JOIN e2ee_devices d ON d.id = g.device_id WHERE g.conversation_id = ? AND d.session_id = ?")
                .params(conv, sid).query(Long.class).optional().orElse(null));
        Page page = page(conv, after);
        List<Map<String, Object>> entries = db.sql("SELECT l.*, m.reply_to_id FROM e2ee_log l LEFT JOIN messages m ON m.id = l.message_id "
                + "WHERE l.conversation_id = ? AND l.id > ? AND l.id <= ? ORDER BY l.id").params(conv, after, page.last()).query((r, i) -> {
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("id", r.getLong("id"));
                    e.put("kind", r.getString("kind"));
                    e.put("generation", r.getLong("generation"));
                    e.put("epoch", r.getLong("epoch"));
                    e.put("senderId", r.getLong("sender_id"));
                    e.put("deviceId", r.getString("device_id"));
                    e.put("clientId", r.getString("client_id"));
                    e.put("messageId", r.getObject("message_id"));
                    e.put("replyToId", r.getObject("reply_to_id"));
                    e.put("data", r.getString("data"));
                    e.put("welcome", r.getString("welcome"));
                    e.put("at", r.getLong("created_at"));
                    return e;
                }).list();
        out.put("entries", entries);
        out.put("more", page.more());
        // Lets a device notice that the server was reset or restored and now uses the same numbers for something else.
        out.put("afterAt", db.sql("SELECT created_at FROM e2ee_log WHERE id = ? AND conversation_id = ?").params(after, conv).query(Long.class).optional().orElse(null));
        return out;
    }

    private record Page(long last, boolean more) {}

    /** Where a page ends: after PAGE entries or about PAGE_CHARS, so that a slow connection can always catch up. */
    private Page page(long conv, long after) {
        List<long[]> next = db.sql("SELECT id, COALESCE(LENGTH(data), 0) + COALESCE(LENGTH(welcome), 0) FROM e2ee_log WHERE conversation_id = ? AND id > ? ORDER BY id LIMIT ?")
                .params(conv, after, PAGE).query((r, i) -> new long[]{r.getLong(1), r.getLong(2)}).list();
        long last = after, chars = 0;
        for (long[] e : next) {
            chars += e[1];
            if (last != after && chars > PAGE_CHARS) return new Page(last, true);
            last = e[0];
        }
        return new Page(last, next.size() == PAGE);
    }

    /** Who to tell, as {conversation, user}, after devices of this user were signed out: their keys must go. */
    public List<long[]> toldAboutSignOut(long uid) {
        return db.sql("SELECT DISTINCT g.conversation_id, m.user_id FROM e2ee_group_devices g JOIN e2ee_devices d ON d.id = g.device_id JOIN sessions s ON s.id = d.session_id "
                + "JOIN conversation_members m ON m.conversation_id = g.conversation_id WHERE d.user_id = ? AND s.revoked = TRUE").param(uid).query((r, i) -> new long[]{r.getLong(1), r.getLong(2)}).list();
    }

    /**
     * Accepts one commit per epoch: the caller names the epoch it builds on and loses if another commit came first.
     * Without a commit it starts a new group (the first one, or one for a device that could not follow).
     */
    @Transactional
    public Map<String, Object> commit(long uid, long sid, long conv, long generation, long epoch, String commit, String welcome, Set<String> devices) {
        db.sql("SELECT id FROM conversations WHERE id = ? FOR UPDATE").param(conv).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Conversation"));
        requireMember(conv, uid);
        String device = deviceOf(sid);
        Group g = group(conv).orElse(new Group(0, 0));
        if (generation != g.generation() || commit != null && (epoch != g.epoch() || !inGroup(conv, device)))
            throw ApiException.conflict("stale_epoch", "The group changed in the meantime");
        Set<String> active = new HashSet<>();
        for (Device d : activeDevices(conv)) active.add(d.id());
        if (!active.containsAll(devices) || !devices.contains(device)) throw ApiException.conflict("members_changed", "The members changed in the meantime");

        boolean fresh = commit == null;
        Group next = fresh ? new Group(g.generation() + 1, 1) : new Group(g.generation(), g.epoch() + 1);
        if (g.generation() == 0) db.sql("INSERT INTO e2ee_groups (conversation_id, generation, epoch) VALUES (?, ?, ?)").params(conv, next.generation(), next.epoch()).update();
        else db.sql("UPDATE e2ee_groups SET generation = ?, epoch = ? WHERE conversation_id = ?").params(next.generation(), next.epoch(), conv).update();
        append(conv, fresh ? "welcome" : "commit", next, uid, device, null, null, commit, welcome);
        long entry = db.sql("SELECT MAX(id) FROM e2ee_log WHERE conversation_id = ?").param(conv).query(Long.class).single();
        updateRoster(conv, fresh, devices, entry);
        return Map.of("generation", next.generation(), "epoch", next.epoch(), "id", entry);
    }

    private void updateRoster(long conv, boolean fresh, Set<String> devices, long entry) {
        List<String> before = fresh ? List.of() : db.sql("SELECT device_id FROM e2ee_group_devices WHERE conversation_id = ?").param(conv).query(String.class).list();
        if (fresh) db.sql("DELETE FROM e2ee_group_devices WHERE conversation_id = ?").param(conv).update();
        for (String gone : before) if (!devices.contains(gone)) db.sql("DELETE FROM e2ee_group_devices WHERE conversation_id = ? AND device_id = ?").params(conv, gone).update();
        for (String d : devices) if (!before.contains(d)) db.sql("INSERT INTO e2ee_group_devices (conversation_id, device_id, since_entry) VALUES (?, ?, ?)").params(conv, d, entry).update();
    }

    private boolean inGroup(long conv, String device) {
        return db.sql("SELECT COUNT(*) FROM e2ee_group_devices WHERE conversation_id = ? AND device_id = ?").params(conv, device).query(Long.class).single() > 0;
    }

    private void append(long conv, String kind, Group g, long uid, String device, String clientId, Long messageId, String data, String welcome) {
        db.sql("INSERT INTO e2ee_log (conversation_id, kind, generation, epoch, sender_id, device_id, client_id, message_id, data, welcome, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(conv, kind, g.generation(), g.epoch(), uid, device, clientId, messageId, data, welcome, System.currentTimeMillis()).update();
    }

    /**
     * Empties key changes that every device of the group has processed. The rows stay: devices check their place in the
     * log by them. The age leaves time for a device that was signed out before it had read everything.
     */
    public int trimKeyChanges(long before) {
        return db.sql("UPDATE e2ee_log SET data = NULL, welcome = NULL WHERE kind IN ('welcome', 'commit') AND (data IS NOT NULL OR welcome IS NOT NULL) AND created_at < ? "
                + "AND id <= (SELECT MIN(g.seen_entry) FROM e2ee_group_devices g WHERE g.conversation_id = e2ee_log.conversation_id)").param(before).update();
    }

    // ---- called by ChatService inside its transaction, holding the conversation's row lock ----

    /** Decides whether a message may be stored: never as plaintext once a group exists, never with outdated keys. */
    public void check(long conv, long sid, Cipher c) {
        Optional<Group> g = group(conv);
        if (c == null) {
            if (g.isPresent()) throw ApiException.conflict("encryption_required", "This chat is end-to-end encrypted. Update CraftPhone to write in it");
            return;
        }
        if (g.isEmpty() || g.get().generation() != c.generation() || g.get().epoch() != c.epoch() || !inGroup(conv, deviceOf(sid)))
            throw ApiException.conflict("stale_epoch", "The group changed in the meantime");
        long gone = db.sql("SELECT COUNT(*) FROM e2ee_group_devices g WHERE g.conversation_id = ? AND g.device_id NOT IN (SELECT d.id " + ACTIVE + ")")
                .params(conv, conv, System.currentTimeMillis()).query(Long.class).single();
        if (gone > 0) throw ApiException.conflict("members_changed", "Someone left; the keys must be changed first");
    }

    public void store(long conv, long uid, long sid, String kind, String clientId, long messageId, Cipher c) {
        append(conv, kind, new Group(c.generation(), c.epoch()), uid, deviceOf(sid), clientId, messageId, c.data(), null);
    }

    /** Removes a deleted message's ciphertext; the empty entry stays so devices can check their place in the log. */
    public void erase(long messageId) { db.sql("UPDATE e2ee_log SET kind = 'erased', data = NULL WHERE message_id = ?").param(messageId).update(); }
}
