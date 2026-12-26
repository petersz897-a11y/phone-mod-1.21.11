package dev.craftphone.backend;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** A database from before the encryption (V4) with chats in it: V5 and V6 change nothing in them and mark them as not encrypted. */
class UpgradeTest {
    @Test void h2() {
        upgrade(new DriverManagerDataSource("jdbc:h2:mem:upgrade;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"));
    }

    @Test void postgres() throws Exception {
        try (EmbeddedPostgres pg = EmbeddedPostgres.builder().start()) { upgrade(pg.getPostgresDatabase()); }
    }

    private static void upgrade(DataSource source) {
        Flyway.configure().dataSource(source).target("4").load().migrate();
        JdbcClient db = JdbcClient.create(source);
        for (int u = 1; u <= 3; u++)
            db.sql("INSERT INTO users (username, username_lower, display_name, password_hash, created_at) VALUES (?, ?, ?, 'x', 1)").params("User" + u, "user" + u, "User " + u).update();
        db.sql("INSERT INTO conversations (type, name, last_seq, created_at) VALUES ('direct', NULL, 3, 1), ('group', 'Builders', 2, 1)").update();
        List<Long> users = db.sql("SELECT id FROM users ORDER BY id").query(Long.class).list(), chats = db.sql("SELECT id FROM conversations ORDER BY id").query(Long.class).list();
        for (int i = 0; i < 5; i++) {
            db.sql("INSERT INTO messages (conversation_id, seq, sender_id, client_id, body, deleted, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)")
                    .params(chats.get(i / 3), i % 3 + 1, users.get(i % 3), "c" + i, i == 1 ? "" : "Grüße \uD83D\uDC4B number " + i + " " + "x".repeat(i == 4 ? 3900 : 0), i == 1, 100 + i).update();
        }
        Map<String, List<Map<String, Object>>> before = new LinkedHashMap<>();
        for (String t : List.of("users", "conversations", "messages")) before.put(t, db.sql("SELECT * FROM " + t + " ORDER BY id").query().listOfRows());
        assertEquals(5, before.get("messages").size());

        assertEquals(2, Flyway.configure().dataSource(source).load().migrate().migrationsExecuted);

        before.forEach((t, rows) -> {
            List<Map<String, Object>> after = db.sql("SELECT * FROM " + t + " ORDER BY id").query().listOfRows();
            if (t.equals("messages")) after.forEach(r -> assertEquals(false, r.remove("encrypted")));
            if (t.equals("users")) after.forEach(r -> assertEquals(false, r.remove("bridge")));
            assertEquals(rows, after, t);
        });
    }
}
