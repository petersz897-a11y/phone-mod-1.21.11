package dev.craftphone.backend.auth;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.Props;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.gifts.GiftService;
import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.users.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    public record RegisterRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9_]{3,20}", message = "3-20 letters, digits or _") String username,
                                  @Size(max = 32) String displayName,
                                  @NotBlank @Size(min = 8, max = 64, message = "must be 8-64 characters") String password,
                                  @Size(max = 100) String inviteCode) {}
    public record LoginRequest(@NotBlank @Size(max = 64) String username, @NotBlank @Size(max = 200) String password) {}
    public record RefreshRequest(@NotBlank @Size(max = 200) String refreshToken) {}

    private static final Logger LOG = LoggerFactory.getLogger(AuthController.class);
    static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(11);
    // Compared against when the username does not exist, so both paths cost one bcrypt check.
    private static final String DUMMY_HASH = ENCODER.encode("not-a-real-password-for-timing");

    private final JdbcClient db;
    private final TokenService tokens;
    private final UserService users;
    private final GiftService gifts;
    private final RateLimiter limiter;
    private final Presence presence;
    private final Props props;
    private final dev.craftphone.backend.calls.CallService calls;
    private final dev.craftphone.backend.chat.ConversationLifecycle lifecycle;
    private final dev.craftphone.backend.e2ee.E2eeService e2ee;

    public AuthController(JdbcClient db, TokenService tokens, UserService users, GiftService gifts, RateLimiter limiter, Presence presence, Props props,
                          dev.craftphone.backend.calls.CallService calls, dev.craftphone.backend.chat.ConversationLifecycle lifecycle,
                          dev.craftphone.backend.e2ee.E2eeService e2ee) {
        this.calls = calls; this.lifecycle = lifecycle; this.e2ee = e2ee;
        this.db = db; this.tokens = tokens; this.users = users; this.gifts = gifts; this.limiter = limiter; this.presence = presence; this.props = props;
    }

    /** bcrypt uses 72 bytes and refuses more; letters outside English take two to four each. */
    private static String fits(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw ApiException.badRequest("invalid_request", "That password is too long. Use fewer special letters");
        return password;
    }

    /** The others take the signed-out devices out of their encrypted chats now, not only with the next message. */
    private void signedOut(long uid) { for (long[] t : e2ee.toldAboutSignOut(uid)) presence.send(t[1], "e2ee.changed", Map.of("conversationId", t[0])); }

    private Map<String, Object> tokenBody(TokenService.Tokens t, long userId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accessToken", t.accessToken());
        m.put("refreshToken", t.refreshToken());
        m.put("expiresIn", t.expiresIn());
        m.put("user", users.self(userId));
        return m;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, Object> register(@Valid @RequestBody RegisterRequest r, HttpServletRequest req) {
        limiter.check("auth:" + req.getRemoteAddr(), props.authAttemptsPerMinute(), 60_000);
        if (!invited(r.inviteCode())) throw ApiException.forbidden("invite_required", "This server needs a valid invite code. Ask its owner");
        String display = r.displayName() == null || r.displayName().isBlank() ? r.username() : r.displayName().strip();
        long now = System.currentTimeMillis();
        try {
            db.sql("INSERT INTO users (username, username_lower, display_name, password_hash, created_at) VALUES (?, ?, ?, ?, ?)")
                    .params(r.username(), r.username().toLowerCase(), display, ENCODER.encode(fits(r.password())), now).update();
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("username_taken", "That username is taken");
        }
        long id = db.sql("SELECT id FROM users WHERE username_lower = ?").param(r.username().toLowerCase()).query(Long.class).single();
        gifts.grantStarter(id);
        tokens.audit(id, "register");
        return tokenBody(tokens.issue(id, req.getHeader("User-Agent")), id);
    }

    private boolean invited(String code) {
        String wanted = props.inviteCode();
        return wanted == null || wanted.isBlank() || code != null && MessageDigest.isEqual(wanted.getBytes(StandardCharsets.UTF_8), code.strip().getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest r, HttpServletRequest req) {
        limiter.check("auth:" + req.getRemoteAddr(), props.authAttemptsPerMinute(), 60_000);
        Optional<Map<String, Object>> row = db.sql("SELECT id, username, bridge, password_hash, suspended_until FROM users WHERE username_lower = ?")
                .param(r.username().toLowerCase()).query().listOfRows().stream().findFirst();
        boolean server = row.isPresent() && Boolean.TRUE.equals(row.get().get("bridge"));
        // A server's long random secret can't be guessed; this limit would only let strangers lock the server out by its name.
        if (!server) limiter.check("login:" + r.username().toLowerCase(), props.authAttemptsPerMinute(), 60_000);
        boolean ok = ENCODER.matches(r.password(), row.map(x -> (String) x.get("password_hash")).orElse(DUMMY_HASH)) && row.isPresent();
        if (!ok) {
            if (server) LOG.warn("Refused a sign-in as the server {} with a wrong secret, from {}", row.get().get("username"), req.getRemoteAddr());
            tokens.audit(row.map(x -> ((Number) x.get("id")).longValue()).orElse(null), "login_failed");
            throw ApiException.unauthorized("Wrong username or password");
        }
        long id = ((Number) row.get().get("id")).longValue();
        Object susp = row.get().get("suspended_until");
        if (susp != null && ((Number) susp).longValue() > System.currentTimeMillis()) throw ApiException.forbidden("suspended", "This account is suspended");
        tokens.audit(id, "login");
        return tokenBody(tokens.issue(id, req.getHeader("User-Agent")), id);
    }

    @PostMapping("/refresh")
    public Map<String, Object> refresh(@Valid @RequestBody RefreshRequest r, HttpServletRequest req) {
        limiter.check("refresh:" + req.getRemoteAddr(), 60, 60_000);
        TokenService.Tokens t = tokens.rotate(r.refreshToken());
        long uid = db.sql("SELECT user_id FROM sessions WHERE id = ?").param(t.sessionId()).query(Long.class).single();
        return tokenBody(t, uid);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestAttribute(AuthInterceptor.SID) long sid, @RequestAttribute(AuthInterceptor.UID) long uid) {
        tokens.revoke(sid);
        tokens.audit(uid, "logout");
        presence.closeSession(uid, sid);
        signedOut(uid);
    }

    @GetMapping("/sessions")
    public List<Map<String, Object>> sessions(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestAttribute(AuthInterceptor.SID) long sid) {
        return tokens.list(uid, sid);
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        if (!tokens.revokeOwn(uid, id)) throw ApiException.notFound("Session");
        presence.closeSession(uid, id);
        signedOut(uid);
    }

    @PostMapping("/sessions/revoke-others")
    public Map<String, Object> revokeOthers(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestAttribute(AuthInterceptor.SID) long sid) {
        int revoked = tokens.revokeOthers(uid, sid);
        presence.closeOthers(uid, sid);
        signedOut(uid);
        return Map.of("revoked", revoked);
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestAttribute(AuthInterceptor.SID) long sid,
                               @RequestBody Map<String, String> body) {
        String current = body.getOrDefault("currentPassword", ""), next = body.getOrDefault("newPassword", "");
        limiter.check("password:" + uid, 5, 60_000);
        if (next.length() < 8 || next.length() > 64) throw ApiException.badRequest("invalid_request", "New password must be 8-64 characters");
        String hash = db.sql("SELECT password_hash FROM users WHERE id = ?").param(uid).query(String.class).single();
        if (!ENCODER.matches(current, hash)) throw ApiException.forbidden("wrong_password", "Current password is wrong");
        db.sql("UPDATE users SET password_hash = ? WHERE id = ?").params(ENCODER.encode(fits(next)), uid).update();
        tokens.revokeOthers(uid, sid);
        presence.closeOthers(uid, sid);
        tokens.audit(uid, "password_changed");
        signedOut(uid);
    }

    /** Deletes the account and everything that cascades from it (messages, friendships, gifts, sessions). */
    @DeleteMapping("/account")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void deleteAccount(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, String> body) {
        limiter.check("password:" + uid, 5, 60_000);
        String hash = db.sql("SELECT password_hash FROM users WHERE id = ?").param(uid).query(String.class).single();
        if (!ENCODER.matches(body.getOrDefault("password", ""), hash)) throw ApiException.forbidden("wrong_password", "Password is wrong");
        calls.removeUser(uid); // leave or decline live calls while the user still exists
        lifecycle.deleteUser(uid); // memberships go; empty conversations go; groups keep an owner
        db.sql("INSERT INTO audit_log (user_id, action, created_at) VALUES (NULL, ?, ?)").params("account_deleted:" + uid, System.currentTimeMillis()).update();
        presence.closeAll(uid);
    }
}
