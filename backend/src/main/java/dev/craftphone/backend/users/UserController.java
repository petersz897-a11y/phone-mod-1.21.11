package dev.craftphone.backend.users;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.realtime.RealtimeHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {
    private final UserService users;
    private final JdbcClient db;
    private final RealtimeHandler realtime;

    public UserController(UserService users, JdbcClient db, RealtimeHandler realtime) {
        this.users = users;
        this.db = db;
        this.realtime = realtime;
    }

    @GetMapping("/me")
    public Map<String, Object> me(@RequestAttribute(AuthInterceptor.UID) long uid) { return users.self(uid); }

    @PatchMapping("/me")
    public Map<String, Object> update(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        str(body, "displayName", 1, 32).ifPresent(v -> db.sql("UPDATE users SET display_name = ? WHERE id = ?").params(v, uid).update());
        str(body, "bio", 0, 160).ifPresent(v -> db.sql("UPDATE users SET bio = ? WHERE id = ?").params(v, uid).update());
        str(body, "statusMessage", 0, 60).ifPresent(v -> db.sql("UPDATE users SET status_message = ? WHERE id = ?").params(v, uid).update());
        str(body, "profileVisibility", 1, 16).ifPresent(v -> {
            if (!List.of("public", "friends", "private").contains(v)) throw ApiException.badRequest("invalid_request", "profileVisibility: public, friends or private");
            db.sql("UPDATE users SET profile_visibility = ? WHERE id = ?").params(v, uid).update();
        });
        if (body.get("allowRequests") instanceof Boolean b) db.sql("UPDATE users SET allow_requests = ? WHERE id = ?").params(b, uid).update();
        boolean privacyChanged = false;
        privacyChanged |= choice(body, "discoverable", UserService.DISCOVERABLE, "discoverable", uid);
        privacyChanged |= choice(body, "showStatus", UserService.AUDIENCES, "show_status", uid);
        privacyChanged |= choice(body, "shareServer", UserService.AUDIENCES, "share_server", uid);
        for (String[] f : new String[][]{{"showActivity", "show_activity"}, {"showMutuals", "show_mutuals"},
                {"allowEncounters", "allow_encounters"}, {"showHeldPhone", "show_held_phone"}}) {
            if (body.get(f[0]) instanceof Boolean b) {
                db.sql("UPDATE users SET " + f[1] + " = ? WHERE id = ?").params(b, uid).update(); // column names are constants above
                privacyChanged = true;
            }
        }
        var status = str(body, "status", 1, 16);
        status.ifPresent(v -> {
            if (!UserService.STATUSES.contains(v)) throw ApiException.badRequest("invalid_request", "status: online, away, busy or invisible");
            db.sql("UPDATE users SET status = ? WHERE id = ?").params(v, uid).update();
        });
        if (status.isPresent() || privacyChanged) realtime.broadcastPresence(uid, true);
        return users.self(uid);
    }

    /** Validates an enumerated setting and stores it; returns whether the body contained it. */
    private boolean choice(Map<String, Object> body, String key, java.util.Set<String> allowed, String column, long uid) {
        var v = str(body, key, 1, 20);
        if (v.isEmpty()) return false;
        if (!allowed.contains(v.get())) throw ApiException.badRequest("invalid_request", key + ": one of " + String.join(", ", new java.util.TreeSet<>(allowed)));
        db.sql("UPDATE users SET " + column + " = ? WHERE id = ?").params(v.get(), uid).update(); // column is a constant from the caller
        return true;
    }

    private static java.util.Optional<String> str(Map<String, Object> body, String key, int min, int max) {
        if (!body.containsKey(key) || body.get(key) == null) return java.util.Optional.empty();
        if (!(body.get(key) instanceof String s)) throw ApiException.badRequest("invalid_request", key + " must be text");
        String v = s.strip();
        if (v.length() < min || v.length() > max) throw ApiException.badRequest("invalid_request", key + " must be " + min + "-" + max + " characters");
        return java.util.Optional.of(v);
    }

    @GetMapping("/search")
    public List<Map<String, Object>> search(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestParam String q) {
        if (q.isBlank() || q.length() > 32) throw ApiException.badRequest("invalid_request", "Search text must be 1-32 characters");
        return users.search(uid, q.strip());
    }

    /** Friends the viewer and this user have in common, if the user allows it to be shown. */
    @GetMapping("/{id}/mutuals")
    public List<Map<String, Object>> mutuals(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        if (users.blockedEitherWay(uid, id) && uid != id) throw ApiException.notFound("User");
        if (!Boolean.TRUE.equals(users.row(id).get("show_mutuals"))) return List.of();
        return users.mutualIds(uid, id).stream().map(users::summary).toList();
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        if (users.blockedEitherWay(uid, id) && uid != id) throw ApiException.notFound("User");
        Map<String, Object> m = users.view(uid, id);
        m.put("relationship", users.relationship(uid, id));
        return m;
    }
}
