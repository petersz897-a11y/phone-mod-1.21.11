package dev.craftphone.backend.social;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.users.UserService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Friend requests, friendships, blocks and reports. Every rule is checked here, never trusted from the client. */
@RestController
@RequestMapping("/api/v1")
public class SocialController {
    private final JdbcClient db;
    private final UserService users;
    private final Presence presence;
    private final RateLimiter limiter;

    public SocialController(JdbcClient db, UserService users, Presence presence, RateLimiter limiter) {
        this.db = db; this.users = users; this.presence = presence; this.limiter = limiter;
    }

    @GetMapping("/friends")
    public List<Map<String, Object>> friends(@RequestAttribute(AuthInterceptor.UID) long uid) {
        return db.sql("SELECT friend_id, created_at FROM friendships WHERE user_id = ? ORDER BY created_at").param(uid).query().listOfRows().stream()
                .map(r -> Map.<String, Object>of("user", users.view(uid, ((Number) r.get("friend_id")).longValue()), "since", r.get("created_at")))
                .toList();
    }

    @GetMapping("/friends/requests")
    public Map<String, Object> requests(@RequestAttribute(AuthInterceptor.UID) long uid) {
        var incoming = db.sql("SELECT id, from_id, created_at FROM friend_requests WHERE to_id = ? ORDER BY created_at DESC").param(uid).query().listOfRows()
                .stream().map(r -> Map.<String, Object>of("id", r.get("id"), "from", users.view(uid, ((Number) r.get("from_id")).longValue()), "createdAt", r.get("created_at"))).toList();
        var outgoing = db.sql("SELECT id, to_id, created_at FROM friend_requests WHERE from_id = ? ORDER BY created_at DESC").param(uid).query().listOfRows()
                .stream().map(r -> Map.<String, Object>of("id", r.get("id"), "to", users.view(uid, ((Number) r.get("to_id")).longValue()), "createdAt", r.get("created_at"))).toList();
        return Map.of("incoming", incoming, "outgoing", outgoing);
    }

    /** Sends a request. If the other user already asked us, this accepts theirs instead. */
    @PostMapping("/friends/requests")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, Object> request(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        limiter.check("friendreq:" + uid, 20, 60_000);
        if (!(body.get("userId") instanceof Number n)) throw ApiException.badRequest("invalid_request", "userId is required");
        long to = n.longValue();
        if (to == uid) throw ApiException.badRequest("invalid_request", "You cannot add yourself");
        if (!users.exists(to) || users.blockedEitherWay(uid, to)) throw ApiException.notFound("User");
        if (users.areFriends(uid, to)) throw ApiException.conflict("already_friends", "You are already friends");
        Long reverse = db.sql("SELECT id FROM friend_requests WHERE from_id = ? AND to_id = ?").params(to, uid).query(Long.class).optional().orElse(null);
        if (reverse != null) return Map.of("accepted", true, "user", accept(uid, reverse));
        boolean allows = db.sql("SELECT allow_requests FROM users WHERE id = ?").param(to).query(Boolean.class).single();
        if (!allows) throw ApiException.forbidden("requests_closed", "This player is not accepting friend requests");
        try {
            db.sql("INSERT INTO friend_requests (from_id, to_id, created_at) VALUES (?, ?, ?)").params(uid, to, System.currentTimeMillis()).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("already_requested", "Request already sent");
        }
        long id = db.sql("SELECT id FROM friend_requests WHERE from_id = ? AND to_id = ?").params(uid, to).query(Long.class).single();
        presence.send(to, "friend.request", Map.of("id", id, "from", users.view(to, uid)));
        return Map.of("accepted", false, "id", id);
    }

    @PostMapping("/friends/requests/{id}/accept")
    @Transactional
    public Map<String, Object> acceptEndpoint(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        return accept(uid, id);
    }

    private Map<String, Object> accept(long uid, long requestId) {
        Long from = db.sql("SELECT from_id FROM friend_requests WHERE id = ? AND to_id = ?").params(requestId, uid).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Request"));
        long now = System.currentTimeMillis();
        db.sql("DELETE FROM friend_requests WHERE (from_id = ? AND to_id = ?) OR (from_id = ? AND to_id = ?)").params(from, uid, uid, from).update();
        if (!users.areFriends(uid, from)) {
            db.sql("INSERT INTO friendships (user_id, friend_id, created_at) VALUES (?, ?, ?)").params(uid, from, now).update();
            db.sql("INSERT INTO friendships (user_id, friend_id, created_at) VALUES (?, ?, ?)").params(from, uid, now).update();
        }
        presence.send(from, "friend.accepted", Map.of("user", users.view(from, uid)));
        return users.view(uid, from);
    }

    @PostMapping("/friends/requests/{id}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reject(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        Long from = db.sql("SELECT from_id FROM friend_requests WHERE id = ? AND to_id = ?").params(id, uid).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Request"));
        db.sql("DELETE FROM friend_requests WHERE id = ?").param(id).update();
        presence.send(from, "friend.rejected", Map.of("requestId", id, "user", users.summary(uid)));
    }

    @DeleteMapping("/friends/requests/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        Long to = db.sql("SELECT to_id FROM friend_requests WHERE id = ? AND from_id = ?").params(id, uid).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Request"));
        db.sql("DELETE FROM friend_requests WHERE id = ?").param(id).update();
        presence.send(to, "friend.cancelled", Map.of("requestId", id));
    }

    @DeleteMapping("/friends/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void unfriend(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long userId) {
        if (db.sql("DELETE FROM friendships WHERE (user_id = ? AND friend_id = ?) OR (user_id = ? AND friend_id = ?)").params(uid, userId, userId, uid).update() > 0)
            presence.send(userId, "friend.removed", Map.of("userId", uid));
    }

    @GetMapping("/blocks")
    public List<Map<String, Object>> blocks(@RequestAttribute(AuthInterceptor.UID) long uid) {
        return db.sql("SELECT blocked_id FROM blocks WHERE blocker_id = ?").param(uid).query(Long.class).list().stream().map(users::summary).toList();
    }

    /** Blocking also removes the friendship and any pending requests in either direction. */
    @PostMapping("/blocks/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void block(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long userId) {
        if (uid == userId || !users.exists(userId)) throw ApiException.badRequest("invalid_request", "Cannot block that user");
        unfriend(uid, userId);
        db.sql("DELETE FROM friend_requests WHERE (from_id = ? AND to_id = ?) OR (from_id = ? AND to_id = ?)").params(uid, userId, userId, uid).update();
        if (db.sql("SELECT COUNT(*) FROM blocks WHERE blocker_id = ? AND blocked_id = ?").params(uid, userId).query(Long.class).single() == 0)
            db.sql("INSERT INTO blocks (blocker_id, blocked_id, created_at) VALUES (?, ?, ?)").params(uid, userId, System.currentTimeMillis()).update();
    }

    @DeleteMapping("/blocks/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unblock(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long userId) {
        db.sql("DELETE FROM blocks WHERE blocker_id = ? AND blocked_id = ?").params(uid, userId).update();
    }

    /** Stores a report for moderators. Reporting a message requires being able to see it. */
    @PostMapping("/reports")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> report(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        limiter.check("report:" + uid, 10, 3_600_000);
        Long target = body.get("targetUserId") instanceof Number n ? n.longValue() : null;
        Long message = body.get("messageId") instanceof Number n ? n.longValue() : null;
        String reason = body.get("reason") instanceof String s ? s.strip() : "";
        if (target == null && message == null) throw ApiException.badRequest("invalid_request", "targetUserId or messageId is required");
        if (reason.isEmpty() || reason.length() > 500) throw ApiException.badRequest("invalid_request", "reason must be 1-500 characters");
        if (message != null) {
            long visible = db.sql("SELECT COUNT(*) FROM messages m JOIN conversation_members cm ON cm.conversation_id = m.conversation_id "
                    + "WHERE m.id = ? AND cm.user_id = ?").params(message, uid).query(Long.class).single();
            if (visible == 0) throw ApiException.notFound("Message");
        }
        db.sql("INSERT INTO reports (reporter_id, target_user_id, message_id, reason, created_at) VALUES (?, ?, ?, ?, ?)")
                .params(uid, target, message, reason, System.currentTimeMillis()).update();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "received");
        return out;
    }
}
