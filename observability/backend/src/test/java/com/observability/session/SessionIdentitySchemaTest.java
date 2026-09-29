package com.observability.session;

import com.observability.model.Session;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Executable schema and JPA mapping must agree that a session row is identified by
 * system, producer and session id together (design §N.1.1).
 */
class SessionIdentitySchemaTest {

    @Test
    void sessionIdentityIndexReplacesTheBareSessionIdUniqueIndex() {
        withSchema(database -> {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            assertThat(indexColumns(jdbc, "SESSIONS", "UK_SESSIONS_IDENTITY"))
                    .containsExactly("SYSTEM_KEY", "PRODUCER", "SESSION_ID");
            assertThat(indexColumns(jdbc, "SESSIONS", "IDX_SESSIONS_SID")).isEmpty();
            assertThat(isUnique(jdbc, "SESSIONS", "UK_SESSIONS_IDENTITY")).isTrue();
        });
    }

    @Test
    void turnAndOutboxRowsCarryTheSameIdentityDimensions() {
        withSchema(database -> {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            assertThat(columnExists(jdbc, "SESSIONS", "PRODUCER")).isTrue();
            assertThat(columnExists(jdbc, "SESSION_TURNS", "PRODUCER")).isTrue();
            assertThat(columnExists(jdbc, "SESSION_TURNS", "SYSTEM_KEY")).isTrue();
            assertThat(columnExists(jdbc, "RELIABLE_FACT_OUTBOX", "SYSTEM_KEY")).isTrue();
            assertThat(indexColumns(jdbc, "SESSION_TURNS", "UK_TURNS_SESSION_IDENTITY"))
                    .containsExactly("SYSTEM_KEY", "PRODUCER", "SESSION_ID", "TURN_ID");
        });
    }

    @Test
    void jpaMappingMirrorsTheCompositeIdentity() {
        Table table = Session.class.getAnnotation(Table.class);
        assertThat(table).isNotNull();
        assertThat(Arrays.stream(table.indexes())
                .filter(index -> "uk_sessions_identity".equals(index.name()))
                .map(Index::columnList))
                .containsExactly("system_key, producer, session_id");
        assertThat(Arrays.stream(table.indexes())
                .map(Index::name))
                .doesNotContain("idx_sessions_sid");
    }

    private void withSchema(java.util.function.Consumer<EmbeddedDatabase> assertions) {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        try {
            ResourceDatabasePopulator schema = new ResourceDatabasePopulator(
                    new ClassPathResource("schema.sql"));
            schema.execute(database);
            schema.execute(database);
            assertions.accept(database);
        } finally {
            database.shutdown();
        }
    }

    private List<String> indexColumns(JdbcTemplate jdbc, String table, String index) {
        return jdbc.queryForList(
                "SELECT UPPER(COLUMN_NAME) FROM INFORMATION_SCHEMA.INDEX_COLUMNS "
                        + "WHERE TABLE_NAME = ? AND INDEX_NAME = ? ORDER BY ORDINAL_POSITION",
                String.class, table, index);
    }

    private boolean isUnique(JdbcTemplate jdbc, String table, String index) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                        + "WHERE TABLE_NAME = ? AND INDEX_NAME = ? AND INDEX_TYPE_NAME = 'UNIQUE INDEX'",
                Integer.class, table, index);
        return count != null && count > 0;
    }

    private boolean columnExists(JdbcTemplate jdbc, String table, String column) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                        + "WHERE TABLE_NAME = ? AND COLUMN_NAME = ?",
                Integer.class, table, column);
        return count != null && count > 0;
    }
}
