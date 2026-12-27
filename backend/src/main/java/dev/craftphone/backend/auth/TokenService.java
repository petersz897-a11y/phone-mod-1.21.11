package dev.craftphone.backend.auth;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.Props;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Opaque bearer tokens. Only SHA-256 hashes are stored, so a database leak does not leak usable tokens.
 * Refresh tokens rotate on every use; presenting an already-rotated refresh token revokes that session
 * (it means the token was copied), unless it was rotated a moment ago: then the answer got lost on a bad connection.
 */
@Service
public class TokenService {
    public record Tokens(String accessToken, String refreshToken, long expiresIn, long sessionId) {}
    public record Session(long id, long userId) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    static final long LOST_ANSWER_MS = 120_000;
    private final JdbcClient db;
    private final Props props;

    public TokenService(JdbcClient db, Props props) {
        this.db = db;
        this.props = props;
    }

    static String newToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private long accessMs() { return props.accessTokenMinutes() * 60_000L; }
    private long refreshMs() { return props.refreshTokenDays() * 86_400_000L; }

    public Tokens issue(long userId, String userAgent) {
        long now = System.currentTimeMillis();
        String access = newToken(), refresh = newToken();
        db.sql("INSERT INTO sessions (user_id, access_hash, access_expires, refresh_hash, refresh_expires, user_agent, created_at, last_used) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(userId, hash(access), now + accessMs(), hash(refresh), now + refreshMs(), trim(userAgent), now, now).update();
        long id = db.sql("SELECT id FROM sessions WHERE access_hash = ?").param(hash(access)).query(Long.class).single();
        return new Tokens(access, refresh, accessMs() / 1000, id);
    }

    private static String trim(String ua) { return ua == null ? "" : ua.length() > 200 ? ua.substring(0, 200) : ua; }

    public Optional<Session> resolveAccess(String token) {
        return db.sql("SELECT s.id, s.user_id FROM sessions s JOIN users u ON u.id = s.user_id "
                        + "WHERE s.access_hash = ? AND s.revoked = FALSE AND s.access_expires > ? AND (u.suspended_until IS NULL OR u.suspended_until < ?)")
                .params(hash(token), System.currentTimeMillis(), System.currentTimeMillis())
                .query((rs, i) -> new Session(rs.getLong(1), rs.getLong(2))).optional();
    }

    // The reuse-detection revoke must survive the 401 that follows it.
    @Transactional(noRollbackFor = ApiException.class)
    public Tokens rotate(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) throw ApiException.unauthorized("Session expired");
        String h = hash(refreshToken);
        long now = System.currentTimeMillis();
        Optional<Map<String, Object>> row = db.sql("SELECT id, user_id, refresh_expires, revoked FROM sessions WHERE refresh_hash = ? OR previous_refresh_hash = ? AND revoked = FALSE AND last_used > ?")
                .params(h, h, now - LOST_ANSWER_MS).query().listOfRows().stream().findFirst();
        if (row.isEmpty()) {
            // Reuse of a rotated token: kill the session it belonged to.
            int n = db.sql("UPDATE sessions SET revoked = TRUE WHERE previous_refresh_hash = ?").param(h).update();
            if (n > 0) audit(null, "refresh_reuse_detected");
            throw ApiException.unauthorized("Session expired");
        }
        Map<String, Object> s = row.get();
        if (Boolean.TRUE.equals(s.get("revoked")) || ((Number) s.get("refresh_expires")).longValue() < now) throw ApiException.unauthorized("Session expired");
        long id = ((Number) s.get("id")).longValue();
        String access = newToken(), refresh = newToken();
        int updated = db.sql("UPDATE sessions SET access_hash = ?, access_expires = ?, previous_refresh_hash = ?, refresh_hash = ?, "
                        + "refresh_expires = ?, last_used = ? WHERE id = ? AND revoked = FALSE")
                .params(hash(access), now + accessMs(), h, hash(refresh), now + refreshMs(), now, id).update();
        if (updated != 1) throw ApiException.unauthorized("Session expired"); // revoked meanwhile
        return new Tokens(access, refresh, accessMs() / 1000, id);
    }

    public void revoke(long sessionId) { db.sql("UPDATE sessions SET revoked = TRUE WHERE id = ?").param(sessionId).update(); }

    public int revokeOthers(long userId, long keepSessionId) {
        return db.sql("UPDATE sessions SET revoked = TRUE WHERE user_id = ? AND id <> ? AND revoked = FALSE").params(userId, keepSessionId).update();
    }

    public boolean revokeOwn(long userId, long sessionId) {
        return db.sql("UPDATE sessions SET revoked = TRUE WHERE user_id = ? AND id = ?").params(userId, sessionId).update() == 1;
    }

    public List<Map<String, Object>> list(long userId, long currentSid) {
        return db.sql("SELECT id, user_agent, created_at, last_used FROM sessions WHERE user_id = ? AND revoked = FALSE AND refresh_expires > ? ORDER BY last_used DESC")
                .params(userId, System.currentTimeMillis()).query().listOfRows().stream()
                .map(r -> Map.<String, Object>of("id", r.get("id"), "userAgent", r.get("user_agent"), "createdAt", r.get("created_at"),
                        "lastUsed", r.get("last_used"), "current", ((Number) r.get("id")).longValue() == currentSid))
                .toList();
    }

    public void audit(Long userId, String action) {
        db.sql("INSERT INTO audit_log (user_id, action, created_at) VALUES (?, ?, ?)").params(userId, action, System.currentTimeMillis()).update();
    }
}
