package dev.craftphone.backend.chat;

import dev.craftphone.backend.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** One line per message to or from a connected Minecraft server: who, when and what became of it, never the text. Other chats are not logged. */
@Component
class DeliveryLog {
    private static final Logger LOG = LoggerFactory.getLogger("craftphone.delivery");
    private final JdbcClient db;

    DeliveryLog(JdbcClient db) { this.db = db; }

    void stored(long conv, long from, Object message, Object seq) { if (watched(conv)) LOG.info("stored chat={} seq={} message={} from={}", conv, seq, message, name(from)); }
    void delivered(long conv, long to, long seq) { LOG.info("delivered chat={} up-to-seq={} to={}", conv, seq, name(to)); }

    void refused(long conv, long from, ApiException e) {
        if (e.status() != 409 && watched(conv)) LOG.info("refused chat={} from={} reason={}", conv, name(from), e.code()); // 409: the device tries again with newer keys
    }

    boolean watched(long conv) {
        return db.sql("SELECT COUNT(*) FROM conversation_members m JOIN users u ON u.id = m.user_id WHERE m.conversation_id = ? AND u.bridge = TRUE").param(conv).query(Long.class).single() > 0;
    }

    private String name(long user) { return db.sql("SELECT username FROM users WHERE id = ?").param(user).query(String.class).optional().orElse("?"); }
}
