package dev.craftphone.backend;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Runs the same two-user flow against a real PostgreSQL 17 (embedded binaries), so migrations and SQL are checked on production's database. */
class PostgresFlowTest extends TwoUserFlowTest {
    private static EmbeddedPostgres pg;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry r) throws Exception {
        if (pg == null) pg = EmbeddedPostgres.builder().start();
        r.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "");
    }

    @AfterAll
    static void stop() throws Exception { if (pg != null) pg.close(); }
}
