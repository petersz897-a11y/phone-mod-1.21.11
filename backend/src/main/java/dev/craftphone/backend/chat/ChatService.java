package dev.craftphone.backend.chat;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.e2ee.E2eeService;
import dev.craftphone.backend.users.UserService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Conversation and message storage. Order comes from a per-conversation sequence assigned under a row lock. */
@Service
public class ChatService {
    private final JdbcClient db;
    private final UserService users;
    private final E2eeService e2ee;

    public ChatService(JdbcClient db, UserService users, E2eeService e2ee) {
        this.db = db;
        this.users = users;
        this.e2ee = e2ee;
    }

    public List<Long> members(long conv) {
        return db.sql("SELECT user_id FROM conversation_members WHERE conversation_id = ? ORDER BY joined_at").param(conv).query(Long.class).list();
    }

    public String role(long conv, long uid) {
        return db.sql("SELECT role FROM conversation_members WHERE conversation_id = ? AND user_id = ?").params(conv, uid).query(String.class)
                .optional().orElseThrow(() -> ApiException.notFound("Conversation"));
    }

    public Map<String, Object> conversation(long conv, long viewer) {
        Map<String, Object> c = db.sql("SELECT id, type, name, last_seq, created_at FROM conversations WHERE id = ?").param(conv).query().listOfRows()
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Conversation"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", ((Number) c.get("id")).longValue());
        out.put("type", c.get("type"));
        out.put("name", c.get("name"));
        List<Map<String, Object>> members = new ArrayList<>();
        for (Long m : members(conv)) {
            Map<String, Object> u = users.summary(m);
            u.put("role", role(conv, m));
            members.add(u);
        }
        for (Map<String, Object> u : members) if (receipts((Long) u.get("id"))) u.put("deliveredSeq", deliveredSeq(conv, (Long) u.get("id")));
        out.put("members", members);
        long lastSeq = ((Number) c.get("last_seq")).longValue();
        out.put("lastMessage", lastSeq == 0 ? null : messageBySeq(conv, lastSeq).orElse(null));
        long readSeq = db.sql("SELECT last_read_seq FROM conversation_members WHERE conversation_id = ? AND user_id = ?").params(conv, viewer).query(Long.class).single();
        out.put("unread", db.sql("SELECT COUNT(*) FROM messages WHERE conversation_id = ? AND seq > ? AND sender_id <> ? AND deleted = FALSE")
                .params(conv, readSeq, viewer).query(Long.class).single());
        out.put("createdAt", c.get("created_at"));
        return out;
    }

    public List<Map<String, Object>> list(long uid) {
        List<Long> ids = db.sql("SELECT c.id FROM conversations c JOIN conversation_members m ON m.conversation_id = c.id "
                + "LEFT JOIN messages l ON l.conversation_id = c.id AND l.seq = c.last_seq "
                + "WHERE m.user_id = ? ORDER BY COALESCE(l.created_at, c.created_at) DESC, c.id DESC LIMIT 100").param(uid).query(Long.class).list();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Long id : ids) out.add(conversation(id, uid));
        out.sort((a, b) -> Long.compare(lastTime(b), lastTime(a)));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static long lastTime(Map<String, Object> c) {
        Object lm = c.get("lastMessage");
        return lm instanceof Map<?, ?> m ? ((Number) ((Map<String, Object>) m).get("createdAt")).longValue() : ((Number) c.get("createdAt")).longValue();
    }

    @Transactional
    public long direct(long uid, long other) {
        if (uid == other) throw ApiException.badRequest("invalid_request", "You cannot message yourself");
        if (!users.areFriends(uid, other) || users.blockedEitherWay(uid, other)) throw ApiException.forbidden("not_friends", "You can only message friends");
        String key = Math.min(uid, other) + ":" + Math.max(uid, other);
        Optional<Long> existing = db.sql("SELECT id FROM conversations WHERE direct_key = ?").param(key).query(Long.class).optional();
        if (existing.isPresent()) return existing.get();
        long now = System.currentTimeMillis();
        db.sql("INSERT INTO conversations (type, direct_key, created_by, created_at) VALUES ('direct', ?, ?, ?)").params(key, uid, now).update();
        long id = db.sql("SELECT id FROM conversations WHERE direct_key = ?").param(key).query(Long.class).single();
        addMember(id, uid, "member", now);
        addMember(id, other, "member", now);
        return id;
    }

    @Transactional
    public long group(long uid, String name, List<Long> memberIds, int maxMembers) {
        if (name == null || name.isBlank() || name.strip().length() > 40) throw ApiException.badRequest("invalid_request", "Group name must be 1-40 characters");
        List<Long> distinct = memberIds.stream().distinct().filter(m -> m != uid).toList();
        if (distinct.isEmpty()) throw ApiException.badRequest("invalid_request", "Pick at least one friend");
        if (distinct.size() + 1 > maxMembers) throw ApiException.badRequest("too_many_members", "Groups can have up to " + maxMembers + " members");
        for (Long m : distinct) if (!users.areFriends(uid, m)) throw ApiException.forbidden("not_friends", "You can only add friends to a group");
        distinct.forEach(users::requirePerson);
        long now = System.currentTimeMillis();
        db.sql("INSERT INTO conversations (type, name, created_by, created_at) VALUES ('group', ?, ?, ?)").params(name.strip(), uid, now).update();
        long id = db.sql("SELECT MAX(id) FROM conversations WHERE created_by = ? AND type = 'group'").param(uid).query(Long.class).single();
        addMember(id, uid, "owner", now);
        for (Long m : distinct) addMember(id, m, "member", now);
        return id;
    }

    public void addMember(long conv, long uid, String role, long now) {
        db.sql("INSERT INTO conversation_members (conversation_id, user_id, role, joined_at) VALUES (?, ?, ?, ?)").params(conv, uid, role, now).update();
    }

    public Optional<Map<String, Object>> byClientId(long sender, String clientId) {
        return db.sql("SELECT * FROM messages WHERE sender_id = ? AND client_id = ?").params(sender, clientId).query().listOfRows().stream().findFirst().map(this::toJson);
    }

    /**
     * Stores a message: ciphertext, or a plain body in a conversation that has no encryption yet. Returns the existing
     * one if this clientId was already used (a retried send).
     */
    @Transactional
    public Map<String, Object> send(long uid, long sid, long conv, String clientId, String body, E2eeService.Cipher cipher, Long replyTo) {
        String type = db.sql("SELECT type FROM conversations WHERE id = ?").param(conv).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Conversation"));
        role(conv, uid); // membership check
        if (type.equals("direct")) {
            for (Long m : members(conv)) if (m != uid && (!users.areFriends(uid, m) || users.blockedEitherWay(uid, m)))
                throw ApiException.forbidden("not_friends", "You can only message friends");
        }
        Optional<Map<String, Object>> dup = byClientId(uid, clientId);
        if (dup.isPresent()) return dup.get();
        if (replyTo != null && db.sql("SELECT COUNT(*) FROM messages WHERE id = ? AND conversation_id = ?").params(replyTo, conv).query(Long.class).single() == 0) replyTo = null;
        db.sql("UPDATE conversations SET last_seq = last_seq + 1 WHERE id = ?").param(conv).update(); // row lock serialises senders
        e2ee.check(conv, sid, cipher); // rolls the sequence back when it refuses
        long seq = db.sql("SELECT last_seq FROM conversations WHERE id = ?").param(conv).query(Long.class).single();
        db.sql("INSERT INTO messages (conversation_id, seq, sender_id, body, encrypted, reply_to_id, client_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(conv, seq, uid, cipher == null ? body : "", cipher != null, replyTo, clientId, System.currentTimeMillis()).update();
        db.sql("UPDATE conversation_members SET last_read_seq = ? WHERE conversation_id = ? AND user_id = ?").params(seq, conv, uid).update();
        Map<String, Object> m = messageBySeq(conv, seq).orElseThrow();
        if (cipher != null) e2ee.store(conv, uid, sid, "message", clientId, (Long) m.get("id"), cipher);
        return m;
    }

    public Optional<Map<String, Object>> messageBySeq(long conv, long seq) {
        return db.sql("SELECT * FROM messages WHERE conversation_id = ? AND seq = ?").params(conv, seq).query().listOfRows().stream().findFirst().map(this::toJson);
    }

    public Map<String, Object> message(long id) {
        return db.sql("SELECT * FROM messages WHERE id = ?").param(id).query().listOfRows().stream().findFirst().map(this::toJson)
                .orElseThrow(() -> ApiException.notFound("Message"));
    }

    public List<Map<String, Object>> page(long uid, long conv, Long after, Long before, int limit) {
        role(conv, uid);
        int n = Math.max(1, Math.min(limit, 100));
        List<Map<String, Object>> rows;
        if (after != null) {
            rows = db.sql("SELECT * FROM messages WHERE conversation_id = ? AND seq > ? ORDER BY seq ASC LIMIT ?").params(conv, after, n).query().listOfRows();
        } else {
            long b = before == null ? Long.MAX_VALUE : before;
            rows = new ArrayList<>(db.sql("SELECT * FROM messages WHERE conversation_id = ? AND seq < ? ORDER BY seq DESC LIMIT ?").params(conv, b, n).query().listOfRows());
            java.util.Collections.reverse(rows);
        }
        return rows.stream().map(this::toJson).toList();
    }

    @Transactional
    public Map<String, Object> edit(long uid, long sid, long id, String clientId, String body, E2eeService.Cipher cipher) {
        Map<String, Object> m = message(id);
        if (((Number) ((Map<?, ?>) m.get("sender")).get("id")).longValue() != uid) throw ApiException.forbidden("not_yours", "You can only edit your own messages");
        if (Boolean.TRUE.equals(m.get("deleted"))) throw ApiException.conflict("deleted", "Message was deleted");
        long conv = (Long) m.get("conversationId");
        role(conv, uid); // someone who left can no longer change what they wrote
        db.sql("SELECT id FROM conversations WHERE id = ? FOR UPDATE").param(conv).query(Long.class).single();
        e2ee.check(conv, sid, cipher);
        db.sql("UPDATE messages SET body = ?, encrypted = ?, edited_at = ? WHERE id = ?").params(cipher == null ? body : "", cipher != null, System.currentTimeMillis(), id).update();
        if (cipher != null) e2ee.store(conv, uid, sid, "edit", clientId, id, cipher);
        return message(id);
    }

    /** Delete for everyone: the text is erased from storage; a tombstone keeps ordering intact. */
    @Transactional
    public Map<String, Object> delete(long uid, long id) {
        Map<String, Object> m = message(id);
        long conv = ((Number) m.get("conversationId")).longValue();
        long sender = ((Number) ((Map<?, ?>) m.get("sender")).get("id")).longValue();
        String role = role(conv, uid);
        if (sender != uid && !role.equals("owner") && !role.equals("admin")) throw ApiException.forbidden("not_yours", "You can only delete your own messages");
        db.sql("UPDATE messages SET body = '', deleted = TRUE WHERE id = ?").param(id).update();
        e2ee.erase(id);
        return message(id);
    }

    public void markRead(long uid, long conv, long seq) {
        role(conv, uid);
        long upTo = Math.min(seq, db.sql("SELECT last_seq FROM conversations WHERE id = ?").param(conv).query(Long.class).single()); // or later messages would never be new
        db.sql("UPDATE conversation_members SET last_read_seq = ? WHERE conversation_id = ? AND user_id = ? AND last_read_seq < ?").params(upTo, conv, uid, upTo).update();
    }

    /** A receipt shows that somebody's phone is on, so there are none from people who are invisible or hide their status. */
    public boolean receipts(long uid) {
        return db.sql("SELECT COUNT(*) FROM users WHERE id = ? AND (bridge = TRUE OR status <> 'invisible' AND show_status <> 'nobody')").param(uid).query(Long.class).single() > 0;
    }

    private long deliveredSeq(long conv, long uid) {
        return db.sql("SELECT last_delivered_seq FROM conversation_members WHERE conversation_id = ? AND user_id = ?").params(conv, uid).query(Long.class).single();
    }

    /** Notes that a member's device has everything up to seq. Returns the new position, or 0 when it is not news. */
    public long markDelivered(long uid, long conv, long seq) {
        role(conv, uid);
        long upTo = Math.min(seq, db.sql("SELECT last_seq FROM conversations WHERE id = ?").param(conv).query(Long.class).single());
        return db.sql("UPDATE conversation_members SET last_delivered_seq = ? WHERE conversation_id = ? AND user_id = ? AND last_delivered_seq < ?")
                .params(upTo, conv, uid, upTo).update() == 1 ? upTo : 0;
    }

    private Map<String, Object> toJson(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean deleted = Boolean.TRUE.equals(r.get("deleted"));
        m.put("id", ((Number) r.get("id")).longValue());
        m.put("conversationId", ((Number) r.get("conversation_id")).longValue());
        m.put("seq", ((Number) r.get("seq")).longValue());
        m.put("sender", users.summary(((Number) r.get("sender_id")).longValue()));
        m.put("body", deleted ? "" : r.get("body"));
        m.put("encrypted", r.get("encrypted"));
        Object rid = r.get("reply_to_id");
        if (rid != null && !deleted) {
            db.sql("SELECT id, body, deleted FROM messages WHERE id = ?").param(((Number) rid).longValue()).query().listOfRows().stream().findFirst().ifPresent(x ->
                    m.put("replyTo", Map.of("id", x.get("id"), "body", Boolean.TRUE.equals(x.get("deleted")) ? "Message deleted" : x.get("body"))));
        }
        m.put("createdAt", r.get("created_at"));
        m.put("editedAt", r.get("edited_at"));
        m.put("deleted", deleted);
        m.put("clientId", r.get("client_id"));
        return m;
    }
}
