package dev.craftphone.backend.auth;

import dev.craftphone.backend.common.Props;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the accounts of connected Minecraft servers equal to craftphone.peers in the config file, before the first
 * request is served. The shared secret is the account's password, so signing in, sessions and limits are the usual
 * ones. A new secret, or a peer taken off the list, ends that server's sessions.
 */
@Component
class PeerAccounts {
    private static final Logger LOG = LoggerFactory.getLogger(PeerAccounts.class);
    private static final int MIN_SECRET = 24, MAX_SECRET = 64; // bcrypt reads no more than 72 bytes
    private static final String REMOVED = "removed"; // matches no password
    private final JdbcClient db;
    private final Props props;

    PeerAccounts(JdbcClient db, Props props) { this.db = db; this.props = props; }

    @PostConstruct
    void sync() {
        if (props.inviteCode() != null && props.inviteCode().startsWith("CHANGE_ME")) throw new IllegalStateException("craftphone.invite-code: choose a code of your own");
        Set<String> listed = new HashSet<>();
        for (Props.Peer p : props.peers()) {
            check(p);
            if (!listed.add(p.name().toLowerCase())) throw new IllegalStateException("craftphone.peers: " + p.name() + " is listed twice");
            apply(p);
        }
        for (Map<String, Object> r : db.sql("SELECT id, username, username_lower FROM users WHERE bridge = TRUE AND password_hash <> ?").param(REMOVED).query().listOfRows())
            if (!listed.contains(r.get("username_lower"))) {
                setSecret(((Number) r.get("id")).longValue(), REMOVED);
                LOG.info("{} is no longer in craftphone.peers and was signed out", r.get("username"));
            }
    }

    private static void check(Props.Peer p) {
        if (p.name() == null || !p.name().matches("[A-Za-z0-9_]{3,20}")) throw new IllegalStateException("craftphone.peers: a name must be 3-20 letters, digits or _");
        if (p.secret() == null || p.secret().length() < MIN_SECRET || p.secret().length() > MAX_SECRET || !p.secret().chars().allMatch(c -> c > ' ' && c < 127))
            throw new IllegalStateException("craftphone.peers: the secret of " + p.name() + " must be " + MIN_SECRET + "-" + MAX_SECRET + " random characters without spaces");
    }

    private void apply(Props.Peer p) {
        List<Map<String, Object>> rows = db.sql("SELECT id, bridge, password_hash FROM users WHERE username_lower = ?").param(p.name().toLowerCase()).query().listOfRows();
        if (rows.isEmpty()) {
            db.sql("INSERT INTO users (username, username_lower, display_name, password_hash, bridge, created_at) VALUES (?, ?, ?, ?, TRUE, ?)")
                    .params(p.name(), p.name().toLowerCase(), p.name(), AuthController.ENCODER.encode(p.secret()), System.currentTimeMillis()).update();
            LOG.info("Added the server account {}", p.name());
            return;
        }
        Map<String, Object> r = rows.get(0);
        if (!Boolean.TRUE.equals(r.get("bridge"))) throw new IllegalStateException("craftphone.peers: " + p.name() + " is already a player's account; choose another name");
        String hash = (String) r.get("password_hash");
        if (!hash.equals(REMOVED) && AuthController.ENCODER.matches(p.secret(), hash)) return;
        setSecret(((Number) r.get("id")).longValue(), AuthController.ENCODER.encode(p.secret()));
        LOG.info("{} has a new secret; its old sessions were ended", p.name());
    }

    private void setSecret(long id, String hash) {
        db.sql("UPDATE users SET password_hash = ? WHERE id = ?").params(hash, id).update();
        db.sql("UPDATE sessions SET revoked = TRUE WHERE user_id = ?").param(id).update();
    }
}
