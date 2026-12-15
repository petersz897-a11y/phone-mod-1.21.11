package dev.craftphone.backend.users;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.realtime.Presence;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** User lookups and the public JSON shape of a user. Presence respects "invisible" and is only shown to friends. */
@Service
public class UserService {
    public static final Set<String> STATUSES = Set.of("online", "away", "busy", "invisible");
    private static final String COLS = "id, username, display_name, bio, status, status_message, profile_visibility, created_at";

    private final JdbcClient db;
    private final Presence presence;

    public UserService(JdbcClient db, Presence presence) {
        this.db = db;
        this.presence = presence;
    }

    public Map<String, Object> row(long id) {
        return db.sql("SELECT " + COLS + " FROM users WHERE id = ?").param(id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("User"));
    }

    public boolean exists(long id) { return db.sql("SELECT COUNT(*) FROM users WHERE id = ?").param(id).query(Long.class).single() > 0; }

    public boolean areFriends(long a, long b) {
        return db.sql("SELECT COUNT(*) FROM friendships WHERE user_id = ? AND friend_id = ?").params(a, b).query(Long.class).single() > 0;
    }

    /** True if either user blocked the other. */
    public boolean blockedEitherWay(long a, long b) {
        return db.sql("SELECT COUNT(*) FROM blocks WHERE (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?)")
                .params(a, b, b, a).query(Long.class).single() > 0;
    }

    /** The full profile for its owner. */
    public Map<String, Object> self(long id) {
        Map<String, Object> r = row(id);
        Map<String, Object> m = base(r);
        m.put("bio", r.get("bio"));
        m.put("status", r.get("status"));
        m.put("statusMessage", r.get("status_message"));
        m.put("profileVisibility", r.get("profile_visibility"));
        m.put("online", presence.isConnected(id));
        return m;
    }

    /** What viewer may see of user id. */
    public Map<String, Object> view(long viewer, long id) {
        return view(viewer, row(id));
    }

    public Map<String, Object> view(long viewer, Map<String, Object> r) {
        long id = ((Number) r.get("id")).longValue();
        Map<String, Object> m = base(r);
        if (id == viewer) return self(id);
        boolean friend = areFriends(viewer, id);
        String vis = (String) r.get("profile_visibility");
        if (vis.equals("public") || (vis.equals("friends") && friend)) m.put("bio", r.get("bio"));
        if (friend) {
            String status = (String) r.get("status");
            boolean online = presence.isConnected(id) && !status.equals("invisible");
            m.put("online", online);
            m.put("status", online ? status : "offline");
            m.put("statusMessage", r.get("status_message"));
        } else {
            m.put("online", false);
        }
        return m;
    }

    /** Compact user for message senders and member lists. */
    public Map<String, Object> summary(long id) { return base(row(id)); }

    public Map<Long, Map<String, Object>> summaries(Collection<Long> ids) {
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (Long id : ids) out.computeIfAbsent(id, this::summary);
        return out;
    }

    private static Map<String, Object> base(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", ((Number) r.get("id")).longValue());
        m.put("username", r.get("username"));
        m.put("displayName", r.get("display_name"));
        m.put("createdAt", r.get("created_at"));
        return m;
    }

    public List<Map<String, Object>> search(long viewer, String q) {
        String like = q.toLowerCase().replace("\\", "").replace("%", "").replace("_", "\\_") + "%";
        return db.sql("SELECT " + COLS + " FROM users WHERE (username_lower LIKE ? ESCAPE '\\' OR LOWER(display_name) LIKE ? ESCAPE '\\') "
                        + "AND id NOT IN (SELECT blocker_id FROM blocks WHERE blocked_id = ?) ORDER BY username_lower LIMIT 20")
                .params(like, like, viewer).query().listOfRows().stream().map(r -> {
                    Map<String, Object> m = view(viewer, r);
                    m.put("relationship", relationship(viewer, ((Number) r.get("id")).longValue()));
                    return m;
                }).toList();
    }

    public String relationship(long me, long other) {
        if (me == other) return "self";
        if (areFriends(me, other)) return "friend";
        if (db.sql("SELECT COUNT(*) FROM blocks WHERE blocker_id = ? AND blocked_id = ?").params(me, other).query(Long.class).single() > 0) return "blocked";
        if (db.sql("SELECT COUNT(*) FROM friend_requests WHERE from_id = ? AND to_id = ?").params(me, other).query(Long.class).single() > 0) return "requested";
        if (db.sql("SELECT COUNT(*) FROM friend_requests WHERE from_id = ? AND to_id = ?").params(other, me).query(Long.class).single() > 0) return "incoming";
        return "none";
    }

    public List<Long> friendIds(long id) {
        return db.sql("SELECT friend_id FROM friendships WHERE user_id = ?").param(id).query(Long.class).list();
    }
}
