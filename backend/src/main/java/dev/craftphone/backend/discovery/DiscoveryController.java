package dev.craftphone.backend.discovery;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.users.UserService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Finding other CraftPhone players through the backend, independent of which Minecraft server anyone is on.
 * Every list honours blocks, "discoverable" and the per-user presence privacy applied by {@link UserService#view}.
 */
@RestController
@RequestMapping("/api/v1/discover")
public class DiscoveryController {
    private static final long WEEK = 7L * 24 * 3600 * 1000;
    private final UserService users;
    private final Presence presence;
    private final JdbcClient db;
    private final RateLimiter limiter;

    public DiscoveryController(UserService users, Presence presence, JdbcClient db, RateLimiter limiter) {
        this.users = users;
        this.presence = presence;
        this.db = db;
        this.limiter = limiter;
    }

    /** filter: all | online | minecraft (in Minecraft now) | craftphone (has the phone open now). */
    @GetMapping("/search")
    public List<Map<String, Object>> search(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestParam String q,
                                            @RequestParam(defaultValue = "all") String filter) {
        limiter.check("discover:" + uid, 30, 60_000);
        if (q.isBlank() || q.length() > 32) throw ApiException.badRequest("invalid_request", "Search text must be 1-32 characters");
        String f = filter(filter);
        return users.search(uid, q.strip()).stream().filter(m -> matches(m, f)).toList();
    }

    /** Friends of friends first (most mutual friends), then players you really met in Minecraft, then newcomers. */
    @GetMapping("/suggested")
    public List<Map<String, Object>> suggested(@RequestAttribute(AuthInterceptor.UID) long uid) {
        limiter.check("discover:" + uid, 30, 60_000);
        List<Long> ids = new ArrayList<>(db.sql("""
                SELECT f2.friend_id FROM friendships f1 JOIN friendships f2 ON f2.user_id = f1.friend_id
                WHERE f1.user_id = ? AND f2.friend_id <> ? AND f2.friend_id NOT IN (SELECT friend_id FROM friendships WHERE user_id = ?)
                GROUP BY f2.friend_id ORDER BY COUNT(*) DESC, f2.friend_id LIMIT 30""").params(uid, uid, uid).query(Long.class).list());
        Map<Long, String> reason = new LinkedHashMap<>();
        ids.forEach(id -> reason.put(id, "mutual"));
        db.sql("SELECT other_id FROM encounters WHERE user_id = ? AND last_seen > ? ORDER BY last_seen DESC LIMIT 20")
                .params(uid, System.currentTimeMillis() - WEEK).query(Long.class).list().forEach(id -> reason.putIfAbsent(id, "met"));
        if (reason.size() < 10) {
            db.sql("SELECT id FROM users WHERE id <> ? AND discoverable = 'everyone' ORDER BY created_at DESC LIMIT 20").param(uid)
                    .query(Long.class).list().forEach(id -> reason.putIfAbsent(id, "new"));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : users.rows(reason.keySet())) {
            long id = ((Number) r.get("id")).longValue();
            String rel = users.relationship(uid, id);
            if (!users.canDiscover(uid, r) || rel.equals("friend") || rel.equals("blocked")) continue;
            Map<String, Object> m = users.card(uid, r);
            m.put("reason", reason.get(id));
            out.add(m);
            if (out.size() == 20) break;
        }
        return out;
    }

    /** People online right now whom you may see online (their show_status) and find (their discoverable). */
    @GetMapping("/online")
    public List<Map<String, Object>> online(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestParam(defaultValue = "online") String filter) {
        limiter.check("discover:" + uid, 30, 60_000);
        String f = filter(filter);
        List<Map<String, Object>> out = new ArrayList<>();
        List<Long> ids = presence.connectedUsers().stream().filter(id -> id != uid).sorted().limit(500).toList();
        for (Map<String, Object> r : users.rows(ids)) {
            if (!users.canDiscover(uid, r)) continue;
            Map<String, Object> m = users.card(uid, r);
            if (Boolean.TRUE.equals(m.get("online")) && matches(m, f)) out.add(m);
            if (out.size() == 50) break;
        }
        return out;
    }

    /** Players you were really on the same Minecraft server with in the last week, if they allow it. */
    @GetMapping("/encounters")
    public List<Map<String, Object>> encounters(@RequestAttribute(AuthInterceptor.UID) long uid) {
        limiter.check("discover:" + uid, 30, 60_000);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> e : db.sql("SELECT e.other_id, e.last_seen FROM encounters e JOIN users u ON u.id = e.other_id "
                        + "WHERE e.user_id = ? AND e.last_seen > ? AND u.allow_encounters = TRUE ORDER BY e.last_seen DESC LIMIT 50")
                .params(uid, System.currentTimeMillis() - WEEK).query().listOfRows()) {
            long id = ((Number) e.get("other_id")).longValue();
            if (users.blockedEitherWay(uid, id)) continue;
            Map<String, Object> m = users.card(uid, users.row(id));
            m.put("lastSeen", e.get("last_seen"));
            out.add(m);
        }
        return out;
    }

    private static String filter(String f) {
        if (!List.of("all", "online", "minecraft", "craftphone").contains(f)) throw ApiException.badRequest("invalid_request", "filter: all, online, minecraft or craftphone");
        return f;
    }

    private static boolean matches(Map<String, Object> m, String f) {
        return switch (f) {
            case "online" -> Boolean.TRUE.equals(m.get("online"));
            case "minecraft" -> Boolean.TRUE.equals(m.get("inMinecraft"));
            case "craftphone" -> Boolean.TRUE.equals(m.get("usingCraftPhone"));
            default -> true;
        };
    }
}
