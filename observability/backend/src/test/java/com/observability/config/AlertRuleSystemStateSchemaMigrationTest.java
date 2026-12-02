package com.observability.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.DriverManager;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AlertRuleSystemStateSchemaMigrationTest {

    @Test
    void startupSchemaAddsNullableAcknowledgmentColumnsToLegacyAlertEvents() throws Exception {
        try (var connection = DriverManager.getConnection(
                "jdbc:h2:mem:alert_events_ack_migration;MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE alert_events (
                        id BIGINT PRIMARY KEY,
                        system_key VARCHAR(64),
                        fingerprint VARCHAR(64),
                        status VARCHAR(32),
                        triggered_at TIMESTAMP,
                        resolved_at TIMESTAMP
                    );
                    """);
            statement.execute("""
                    INSERT INTO alert_events (id, system_key, fingerprint, status)
                    VALUES (42, 'mbank-demo', 'legacy-id', 'ACKED');
                    """);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            try (var row = statement.executeQuery("""
                    SELECT id, system_key, fingerprint, status, ack_by, ack_at, ack_note
                    FROM alert_events WHERE id = 42
                    """)) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString("system_key")).isEqualTo("mbank-demo");
                assertThat(row.getString("fingerprint")).isEqualTo("legacy-id");
                assertThat(row.getString("status")).isEqualTo("ACKED");
                assertThat(row.getObject("ack_by")).isNull();
                assertThat(row.getObject("ack_at")).isNull();
                assertThat(row.getObject("ack_note")).isNull();
                assertThat(row.getMetaData().getPrecision(7)).isEqualTo(512);
                assertThat(row.next()).isFalse();
            }
        }
    }

    @Test
    void startupSchemaUpgradesLegacyAnchorsWithoutRewritingThem() throws Exception {
        try (var connection = DriverManager.getConnection(
                "jdbc:h2:mem:alert_state_migration;MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE alert_rule_system_states (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY,
                        rule_id BIGINT NOT NULL,
                        system_key VARCHAR(64) NOT NULL,
                        rule_version INT NOT NULL,
                        breach_started_at TIMESTAMP(9),
                        UNIQUE (rule_id, system_key)
                    );
                    """);
            statement.execute("""
                    INSERT INTO alert_rule_system_states (rule_id, system_key, rule_version, breach_started_at)
                    VALUES (42, 'mbank-demo', 7, TIMESTAMP '2026-12-02 05:06:07.123456789');
                    """);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));

            try (var row = statement.executeQuery("""
                    SELECT system_key, rule_version, breach_started_at, current_value,
                           data_source_status, last_evaluated_at, active_fingerprint
                    FROM alert_rule_system_states WHERE rule_id = 42
                    """)) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString("system_key")).isEqualTo("mbank-demo");
                assertThat(row.getInt("rule_version")).isEqualTo(7);
                assertThat(row.getObject("breach_started_at", LocalDateTime.class))
                        .isEqualTo(LocalDateTime.parse("2026-12-02T05:06:07.123456789"));
                assertThat(row.getObject("current_value")).isNull();
                assertThat(row.getString("data_source_status")).isEqualTo("UNAVAILABLE");
                assertThat(row.getObject("last_evaluated_at")).isNull();
                assertThat(row.getString("active_fingerprint")).isNull();
                assertThat(row.next()).isFalse();
            }
        }
    }

    @Test
    void startupSchemaBackfillsOnlyManagedAutoTiersAndLeavesVersionAttributionUnknown() throws Exception {
        try (var connection = DriverManager.getConnection(
                "jdbc:h2:mem:alert_tier_migration;MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE alert_rules (
                        id BIGINT PRIMARY KEY,
                        rule_name VARCHAR(128) NOT NULL,
                        severity VARCHAR(16),
                        source VARCHAR(32),
                        sync_mode VARCHAR(16),
                        rule_version INT,
                        threshold DOUBLE,
                        breach_started_at TIMESTAMP(9)
                    );
                    """);
            statement.execute("""
                    INSERT INTO alert_rules (id, rule_name, severity, source, sync_mode, rule_version, threshold, breach_started_at)
                    VALUES
                       (1, 'legacy warning', 'WARNING', 'CATALOG_SYNC', 'AUTO', 7, 0.05, TIMESTAMP '2026-12-02 05:06:07.123456789'),
                       (2, 'legacy critical', 'CRITICAL', 'CATALOG_SYNC', 'AUTO', 7, 0.08, TIMESTAMP '2026-12-02 05:06:07.123456789'),
                       (3, 'legacy locked', 'WARNING', 'CATALOG_SYNC', 'LOCKED', 7, 0.06, TIMESTAMP '2026-12-02 05:06:07.123456789'),
                       (4, 'legacy custom', 'CRITICAL', 'CUSTOM', 'AUTO', 7, 0.07, TIMESTAMP '2026-12-02 05:06:07.123456789');
                    """);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));

            try (var rows = statement.executeQuery("""
                    SELECT id, threshold_tier, catalog_version, rule_version, threshold, breach_started_at
                    FROM alert_rules ORDER BY id
                    """)) {
                String[] tiers = {"WARNING", "RISK", null, null};
                double[] thresholds = {0.05, 0.08, 0.06, 0.07};
                for (int index = 0; index < tiers.length; index++) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("id")).isEqualTo(index + 1L);
                    assertThat(rows.getString("threshold_tier")).isEqualTo(tiers[index]);
                    assertThat(rows.getString("catalog_version")).isNull();
                    assertThat(rows.getInt("rule_version")).isEqualTo(7);
                    assertThat(rows.getDouble("threshold")).isEqualTo(thresholds[index]);
                    assertThat(rows.getObject("breach_started_at", LocalDateTime.class))
                            .isEqualTo(LocalDateTime.parse("2026-12-02T05:06:07.123456789"));
                }
                assertThat(rows.next()).isFalse();
            }
        }
    }
}
