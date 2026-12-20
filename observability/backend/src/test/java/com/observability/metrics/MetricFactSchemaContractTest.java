package com.observability.metrics;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetricFactSchemaContractTest {

    @Test
    void schemaIsIdempotentAndFingerprintIsUnique() {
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
            assertThat(tableCount(jdbc, "METRIC_FACT")).isEqualTo(1);
            assertThat(columnCount(jdbc, "METRIC_FACT", "METRIC_ID")).isEqualTo(1);
            assertThat(columnCount(jdbc, "METRIC_FACT", "TAGS_JSON")).isEqualTo(1);
            assertThat(columnCount(jdbc, "METRIC_FACT", "SOURCE_SERIES_KEY")).isEqualTo(1);
            assertThat(columnCount(jdbc, "METRIC_FACT", "TEMPORALITY")).isEqualTo(1);
            assertThat(columnCount(jdbc, "METRIC_FACT", "BUCKET_COUNTS_JSON")).isEqualTo(1);
            assertThat(tableCount(jdbc, "METRIC_INGEST_BATCH")).isEqualTo(1);
            assertThat(columnCount(jdbc, "METRIC_INGEST_BATCH", "FINGERPRINT")).isEqualTo(1);

            insert(jdbc, "fingerprint-1");
            assertThatThrownBy(() -> insert(jdbc, "fingerprint-1"))
                    .isInstanceOf(DataIntegrityViolationException.class);

            insertBatch(jdbc, "batch-fingerprint-1");
            assertThatThrownBy(() -> insertBatch(jdbc, "batch-fingerprint-1"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            database.shutdown();
        }
    }

    private void insert(JdbcTemplate jdbc, String fingerprint) {
        Timestamp now = Timestamp.from(Instant.parse("2026-08-25T10:04:00Z"));
        jdbc.update("""
                        INSERT INTO metric_fact (
                          fingerprint, metric_id, canonical_name, window_start, window_end,
                          agg_window, metric_value, tags_json, instrument_type, temporality,
                          source, status, observed_at, ingested_at, system_key
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'mbank-demo')
                        """,
                fingerprint, "RUN-005", "gen_ai.client.operation.duration", now, now,
                "raw", 420.0, "{}", "TIMER", "CUMULATIVE",
                "otlp", "FRESH", now, now);
    }

    private void insertBatch(JdbcTemplate jdbc, String fingerprint) {
        jdbc.update(
                "INSERT INTO metric_ingest_batch (fingerprint, claimed_at) VALUES (?, ?)",
                fingerprint, Timestamp.from(Instant.parse("2026-08-25T10:04:00Z")));
    }

    private int tableCount(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = ?",
                Integer.class, tableName);
        return count == null ? 0 : count;
    }

    private int columnCount(JdbcTemplate jdbc, String tableName, String columnName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = ? AND COLUMN_NAME = ?",
                Integer.class, tableName, columnName);
        return count == null ? 0 : count;
    }
}
