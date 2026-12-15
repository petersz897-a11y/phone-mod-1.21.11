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
        var status = str(body, "status", 1, 16);
        status.ifPresent(v -> {
            if (!UserService.STATUSES.contains(v)) throw ApiException.badRequest("invalid_request", "status: online, away, busy or invisible");
            db.sql("UPDATE users SET status = ? WHERE id = ?").params(v, uid).update();
        });
        if (status.isPresent()) realtime.broadcastPresence(uid, true);
        return users.self(uid);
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

    @GetMapping("/{id}")
    public Map<String, Object> get(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        if (users.blockedEitherWay(uid, id) && uid != id) throw ApiException.notFound("User");
        Map<String, Object> m = users.view(uid, id);
        m.put("relationship", users.relationship(uid, id));
        return m;
    }
}
