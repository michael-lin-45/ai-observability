package com.observability.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Characterization of real DELETE behavior in disposable H2, never the shared history DB. */
class DataCleanupRetentionSafetyTest {
    private static final String[] TELEMETRY = {"spans", "metric_fact", "logs", "metrics_agg",
            "agent_performance", "token_cost", "tool_calls", "redis_metrics_snapshot"};
    private static final String[] BUSINESS = {"sessions", "session_turns", "session_fact_events",
            "business_events", "reliable_fact_outbox"};
    private JdbcTemplate jdbc;
    private DataCleanupService cleanup;

    @BeforeEach
    void seedOldAndRecentRows() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:retention-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        for (String table : TELEMETRY) {
            String column = switch (table) {
                case "spans" -> "start_time";
                case "metric_fact" -> "ingested_at";
                default -> "\"timestamp\"";
            };
            jdbc.execute("CREATE TABLE " + table + " (" + column + " TIMESTAMP)");
            jdbc.update("INSERT INTO " + table + " VALUES (TIMESTAMP '2020-01-01 00:00:00'), (CURRENT_TIMESTAMP)");
        }
        for (String table : BUSINESS) {
            jdbc.execute("CREATE TABLE " + table + " (start_time TIMESTAMP, \"timestamp\" TIMESTAMP)");
            jdbc.update("INSERT INTO " + table + " VALUES (TIMESTAMP '2020-01-01 00:00:00', TIMESTAMP '2020-01-01 00:00:00')");
        }
        cleanup = new DataCleanupService(java.time.Clock.systemDefaultZone());
        ReflectionTestUtils.setField(cleanup, "dataSource", jdbc.getDataSource());
    }

    @AfterEach
    void closeOnlyTheOwnedInMemoryFixture() {
        if (jdbc != null) jdbc.execute("SHUTDOWN");
    }

    @Test
    void permanentRetentionPreservesOldTelemetryAndBusinessOnBothEntrypoints() {
        ReflectionTestUtils.setField(cleanup, "retentionDays", 0);
        cleanup.cleanupOnStartup();
        cleanup.scheduledCleanup();
        assertCounts(2);
    }

    @Test
    void negativeRetentionAlsoDisablesDeletes() {
        ReflectionTestUtils.setField(cleanup, "retentionDays", -1);
        cleanup.cleanupOnStartup();
        cleanup.scheduledCleanup();
        assertCounts(2);
    }

    @Test
    void positiveRetentionReallyDeletesOldTelemetryButNeverBusinessHistory() {
        ReflectionTestUtils.setField(cleanup, "retentionDays", 7);
        cleanup.cleanupOnStartup();
        cleanup.scheduledCleanup();
        assertCounts(1);
    }

    @Test
    void migrationMaintenancePreservesTelemetryEvenWithPositiveRetention() {
        ReflectionTestUtils.setField(cleanup, "retentionDays", 7);
        ReflectionTestUtils.setField(cleanup, "identityMigrationMaintenance", true);
        cleanup.cleanupOnStartup();
        cleanup.scheduledCleanup();
        assertCounts(2);
    }

    private void assertCounts(int telemetryRows) {
        for (String table : TELEMETRY) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                    .as(table).isEqualTo(telemetryRows);
        }
        for (String table : BUSINESS) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                    .as(table + " is permanent business history").isEqualTo(1);
        }
    }
}
