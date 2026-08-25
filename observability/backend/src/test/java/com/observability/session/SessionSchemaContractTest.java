package com.observability.session;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.assertj.core.api.Assertions.assertThat;

class SessionSchemaContractTest {

    @Test
    void schemaIsIdempotentAndContainsSessionEventReliabilityTables() {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        try {
            ResourceDatabasePopulator schema = new ResourceDatabasePopulator(
                    new ClassPathResource("schema.sql"));
            schema.execute(database);
            schema.execute(database);

            JdbcTemplate jdbc = new JdbcTemplate(database);
            assertThat(tableCount(jdbc, "SESSION_EVENT_INBOX")).isEqualTo(1);
            assertThat(tableCount(jdbc, "SESSION_FACT_EVENTS")).isEqualTo(1);
            assertThat(tableCount(jdbc, "SESSION_EVENT_QUARANTINE")).isEqualTo(1);
            assertThat(columnCount(jdbc, "SESSION_TURNS", "TURN_ID")).isEqualTo(1);
            assertThat(columnCount(jdbc, "SESSION_TURNS", "GRAPH_RUN_ID")).isEqualTo(1);
        } finally {
            database.shutdown();
        }
    }

    private int tableCount(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = ?",
                Integer.class,
                tableName);
        return count == null ? 0 : count;
    }

    private int columnCount(JdbcTemplate jdbc, String tableName, String columnName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = ? AND COLUMN_NAME = ?",
                Integer.class,
                tableName,
                columnName);
        return count == null ? 0 : count;
    }
}
