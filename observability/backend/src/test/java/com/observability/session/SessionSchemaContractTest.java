package com.observability.session;

import com.observability.model.ToolCall;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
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

class SessionSchemaContractTest {

    @Test
    void toolCallIndexUsesPhysicalColumnsInJpaAndExecutableSchema() {
        Table table = ToolCall.class.getAnnotation(Table.class);
        assertThat(table).isNotNull();
        assertThat(Arrays.stream(table.indexes())
                .filter(index -> "idx_mcp_name".equals(index.name()))
                .map(Index::columnList))
                .containsExactly("tool_name, \"timestamp\"");

        EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        try {
            new ResourceDatabasePopulator(new ClassPathResource("schema.sql"))
                    .execute(database);

            JdbcTemplate jdbc = new JdbcTemplate(database);
            List<String> columns = jdbc.query(
                    "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.INDEX_COLUMNS "
                            + "WHERE TABLE_NAME = ? AND INDEX_NAME = ? ORDER BY ORDINAL_POSITION",
                    (resultSet, rowNumber) -> resultSet.getString("COLUMN_NAME"),
                    "TOOL_CALLS",
                    "IDX_MCP_NAME");

            assertThat(columns).containsExactly("TOOL_NAME", "timestamp");
        } finally {
            database.shutdown();
        }
    }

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
            assertThat(tableCount(jdbc, "ANSWER_FEEDBACK")).isEqualTo(1);
            assertThat(tableCount(jdbc, "ANSWER_PRESENTED")).isEqualTo(1);
            assertThat(columnCount(jdbc, "ANSWER_FEEDBACK", "ANSWER_ID")).isEqualTo(1);
            assertThat(columnCount(jdbc, "ANSWER_FEEDBACK", "USER_ID_HASH")).isEqualTo(1);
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
