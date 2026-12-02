package com.observability.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.DriverManager;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AlertRuleSystemStateSchemaMigrationTest {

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
}
