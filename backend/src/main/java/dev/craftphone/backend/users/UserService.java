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

/**
 * User lookups and the JSON shape of a user as one viewer may see it. Presence follows the user's show_status
 * (everyone / friends / nobody) and never reveals "invisible"; activity and server follow show_activity and
 * share_server. "In Minecraft" only ever comes from the user's own game reporting it, never from the connection.
 */
@Service
public class UserService {
    public static final Set<String> STATUSES = Set.of("online", "away", "busy", "invisible");
    public static final Set<String> AUDIENCES = Set.of("everyone", "friends", "nobody");
    public static final Set<String> DISCOVERABLE = Set.of("everyone", "friends_of_friends", "nobody");
    private static final String COLS = "id, username, display_name, bio, status, status_message, profile_visibility, created_at, "
            + "discoverable, show_status, show_activity, share_server, show_mutuals, allow_encounters, show_held_phone, allow_requests, "
            + "mc_uuid, mc_name, mc_verified_at, bridge";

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

    /** Connected Minecraft servers only take part in one-to-one text chats. */
    public void requirePerson(long id) {
        if (db.sql("SELECT COUNT(*) FROM users WHERE id = ? AND bridge = TRUE").param(id).query(Long.class).single() > 0)
            throw ApiException.badRequest("server_account", "This is a Minecraft server. It can only get text messages, in a chat of its own");
    }

    /** True if either user blocked the other. */
    public boolean blockedEitherWay(long a, long b) {
        return db.sql("SELECT COUNT(*) FROM blocks WHERE (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?)")
                .params(a, b, b, a).query(Long.class).single() > 0;
    }

    /** The full profile for its owner, including privacy settings. */
    public Map<String, Object> self(long id) {
        Map<String, Object> r = row(id);
        Map<String, Object> m = base(r);
        m.put("bio", r.get("bio"));
        m.put("status", r.get("status"));
        m.put("statusMessage", r.get("status_message"));
        m.put("profileVisibility", r.get("profile_visibility"));
        m.put("online", presence.isConnected(id));
        putMinecraft(m, r);
        Map<String, Object> privacy = new LinkedHashMap<>();
        privacy.put("discoverable", r.get("discoverable"));
        privacy.put("showStatus", r.get("show_status"));
        privacy.put("showActivity", r.get("show_activity"));
        privacy.put("shareServer", r.get("share_server"));
        privacy.put("showMutuals", r.get("show_mutuals"));
        privacy.put("allowEncounters", r.get("allow_encounters"));
        privacy.put("showHeldPhone", r.get("show_held_phone"));
        privacy.put("allowRequests", r.get("allow_requests"));
        m.put("privacy", privacy);
        return m;
    }

    private static void putMinecraft(Map<String, Object> m, Map<String, Object> r) {
        boolean verified = r.get("mc_verified_at") != null && r.get("mc_uuid") != null;
        m.put("minecraftVerified", verified);
        if (verified) {
            m.put("minecraftName", r.get("mc_name"));
            m.put("minecraftUuid", r.get("mc_uuid"));
        }
    }

    private static boolean allows(String audience, boolean friend) {
        return audience.equals("everyone") || (audience.equals("friends") && friend);
    }

    /** Online state, status and activity of user r as viewer may see them. */
    private void putPresence(Map<String, Object> m, long viewer, Map<String, Object> r, boolean friend) {
        long id = ((Number) r.get("id")).longValue();
        String status = (String) r.get("status");
        boolean online = allows((String) r.get("show_status"), friend) && presence.isConnected(id) && !status.equals("invisible");
        m.put("online", online);
        m.put("status", online ? status : "offline");
        if (!online) return;
        m.put("statusMessage", r.get("status_message"));
        Presence.Activity a = presence.activity(id);
        if (Boolean.TRUE.equals(r.get("show_activity"))) {
            m.put("inMinecraft", a.inMinecraft());
            m.put("usingCraftPhone", a.phoneOpen());
        }
        if (a.server() != null && allows((String) r.get("share_server"), friend)) m.put("server", a.server());
    }

    /** Only the presence part of a view, for live "presence" events. */
    public Map<String, Object> presenceView(long viewer, long id) {
        Map<String, Object> r = row(id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", id);
        putPresence(m, viewer, r, areFriends(viewer, id));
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
        boolean profile = vis.equals("public") || (vis.equals("friends") && friend);
        if (profile) {
            m.put("bio", r.get("bio"));
            putMinecraft(m, r);
        }
        putPresence(m, viewer, r, friend);
        if (Boolean.TRUE.equals(r.get("show_mutuals"))) m.put("mutualFriends", mutualCount(viewer, id));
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
        if (Boolean.TRUE.equals(r.get("bridge"))) m.put("bridge", true); // a Minecraft server, not a person's phone
        return m;
    }

    /** Search by CraftPhone username, display name or verified Minecraft name, honouring each user's "discoverable". */
    public List<Map<String, Object>> search(long viewer, String q) {
        String like = q.toLowerCase().replace("\\", "").replace("%", "").replace("_", "\\_") + "%";
        return db.sql("SELECT " + COLS + " FROM users WHERE (username_lower LIKE ? ESCAPE '\\' OR LOWER(display_name) LIKE ? ESCAPE '\\' "
                        + "OR (mc_verified_at IS NOT NULL AND LOWER(mc_name) LIKE ? ESCAPE '\\')) "
                        + "AND id <> ? ORDER BY username_lower LIMIT 60")
                .params(like, like, like, viewer).query().listOfRows().stream()
                .filter(r -> canDiscover(viewer, r))
                .limit(20).map(r -> card(viewer, r)).toList();
    }

    public List<Map<String, Object>> rows(Collection<Long> ids) {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (Long id : ids) db.sql("SELECT " + COLS + " FROM users WHERE id = ?").param(id).query().listOfRows().stream().findFirst().ifPresent(out::add);
        return out;
    }

    /** A user as shown in lists: view plus relationship. */
    public Map<String, Object> card(long viewer, Map<String, Object> r) {
        Map<String, Object> m = view(viewer, r);
        m.put("relationship", relationship(viewer, ((Number) r.get("id")).longValue()));
        return m;
    }

    /** Whether viewer may find user r in search, suggestions and online lists. Friends can always find each other. */
    public boolean canDiscover(long viewer, Map<String, Object> r) {
        long id = ((Number) r.get("id")).longValue();
        if (id == viewer || blockedEitherWay(viewer, id)) return false;
        if (areFriends(viewer, id)) return true;
        return switch ((String) r.get("discoverable")) {
            case "everyone" -> true;
            case "friends_of_friends" -> mutualCount(viewer, id) > 0;
            default -> false;
        };
    }

    public long mutualCount(long a, long b) {
        if (a == b) return 0;
        return db.sql("SELECT COUNT(*) FROM friendships f1 JOIN friendships f2 ON f2.friend_id = f1.friend_id WHERE f1.user_id = ? AND f2.user_id = ?")
                .params(a, b).query(Long.class).single();
    }

    public List<Long> mutualIds(long a, long b) {
        return db.sql("SELECT f1.friend_id FROM friendships f1 JOIN friendships f2 ON f2.friend_id = f1.friend_id WHERE f1.user_id = ? AND f2.user_id = ? ORDER BY f1.friend_id")
                .params(a, b).query(Long.class).list();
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
