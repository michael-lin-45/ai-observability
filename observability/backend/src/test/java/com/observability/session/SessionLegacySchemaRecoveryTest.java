package com.observability.session;

import com.observability.ObservabilityBackendApplication;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import static org.assertj.core.api.Assertions.assertThat;

/** Reconstructed pre-composite H2 schema, not a customer/production dump or MySQL evidence. */
class SessionLegacySchemaRecoveryTest {
    @TempDir Path scratch;

    @Test void physicalOldSchemaUpgradesWithFrozenEvidenceAndRestoresOnlyToAnIsolatedCopy() throws Exception {
        String source = url("source");
        Path beforeUpgrade = scratch.resolve("before-upgrade.sql");
        try (var connection = DriverManager.getConnection(source, "sa", "")) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            try (var sql = connection.createStatement()) {
                sql.execute("DROP INDEX uk_sessions_identity");
                sql.execute("DROP INDEX uk_turns_session_identity");
                sql.execute("DROP INDEX idx_sessions_system_end_start");
                sql.execute("DROP INDEX idx_turns_system_sid");
                sql.execute("ALTER TABLE sessions DROP COLUMN producer");
                sql.execute("ALTER TABLE sessions DROP COLUMN system_key");
                sql.execute("ALTER TABLE session_turns DROP COLUMN producer");
                sql.execute("ALTER TABLE session_turns DROP COLUMN system_key");
                sql.execute("CREATE UNIQUE INDEX idx_sessions_sid ON sessions(session_id)");
                sql.execute("INSERT INTO sessions(session_id,start_time) VALUES ('legacy-physical','2020-01-01 00:00:00')");
                sql.execute("INSERT INTO session_turns(session_id,turn_id,turn_number,\"timestamp\") "
                        + "VALUES ('legacy-physical','legacy-turn',1,'2020-01-01 00:00:00')");
                sql.execute("INSERT INTO obs_system_producer(producer,system_key,created_at) "
                        + "VALUES ('legacy-p','jiuwenclaw',CURRENT_TIMESTAMP)");
                sql.execute("""
                        INSERT INTO session_fact_events(schema_version,event_id,event_type,occurred_at,
                          received_at,producer,system_key,session_id,turn_id,sequence_no,status,safe_projection_json)
                        VALUES ('1.0','legacy-fact','TURN_COMPLETED','2020-01-01 00:00:00',
                          CURRENT_TIMESTAMP,'legacy-p','jiuwenclaw','legacy-physical','legacy-turn',1,
                          'COMPLETED','{"tokens":17}')
                        """);
                // No auth user has been bootstrapped; this fixture snapshot contains no credentials.
                sql.execute("SCRIPT TO '" + sqlPath(beforeUpgrade) + "'");
            }
        }

        try (var app = new SpringApplicationBuilder(ObservabilityBackendApplication.class)
                .properties(Map.of("OBS_BOOTSTRAP_ADMIN_USERNAME", "old-schema-test-admin",
                        "OBS_BOOTSTRAP_ADMIN_PASSWORD", "Fixture-" + UUID.randomUUID() + "!aA1"))
                .run("--server.port=0", "--server.address=127.0.0.1", "--management.server.port=0",
                        "--management.server.address=127.0.0.1", "--spring.datasource.url=" + source,
                        "--spring.jpa.hibernate.ddl-auto=none", "--spring.sql.init.mode=never",
                        "--observability.session.identity-migration.run-on-startup=true",
                        "--observability.session.composite-identity.enabled=true",
                        "--observability.alerts.scheduler-enabled=false", "--observability.metrics.cache.enabled=false")) {
            var jdbc = app.getBean(JdbcTemplate.class);
            assertThat(app.getBean(MigrationIntegrityProbe.class).verify().faulted()).isFalse();
            assertThat(jdbc.queryForObject("SELECT producer FROM sessions WHERE session_id='legacy-physical'", String.class))
                    .isEqualTo("legacy-p");
            assertThat(jdbc.queryForObject("SELECT system_key FROM sessions WHERE session_id='legacy-physical'", String.class))
                    .isEqualTo("jiuwenclaw");
            assertThat(jdbc.queryForObject("SELECT total_tokens FROM sessions WHERE session_id='legacy-physical'", Long.class))
                    .isEqualTo(17L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_backup_sessions", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_backup_session_turns", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT frozen_fact_rows FROM obs_migration_state WHERE migration_key='session-identity-v1'", Long.class))
                    .isEqualTo(1L);
            assertThat(app.getBean(SessionIdentityMigration.class).run().rebuiltProjections()).isZero();

            // Restore the offline first snapshot to a DIFFERENT database, never downgrade the live source.
            String restored = url("isolated-restore");
            try (var copy = DriverManager.getConnection(restored, "sa", ""); var sql = copy.createStatement()) {
                sql.execute("RUNSCRIPT FROM '" + sqlPath(beforeUpgrade) + "'");
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_name='sessions' AND column_name IN ('system_key','producer')")) {
                    rows.next();
                    assertThat(rows.getInt(1)).isZero();
                }
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM sessions WHERE session_id='legacy-physical'")) {
                    rows.next();
                    assertThat(rows.getInt(1)).isEqualTo(1);
                }
                // Restoring a pre-migration copy cannot restore a COMPLETED marker accidentally.
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM obs_migration_state WHERE migration_key='session-identity-v1'")) {
                    rows.next();
                    assertThat(rows.getInt(1)).isZero();
                }
            }
            assertThat(app.getBean(MigrationIntegrityProbe.class).verify().faulted()).isFalse();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE producer='legacy-p'", Long.class)).isEqualTo(1L);
        }
    }

    private static String url(String label) {
        return "jdbc:h2:mem:" + label + "-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    }

    private static String sqlPath(Path file) { return file.toAbsolutePath().toString().replace('\\', '/').replace("'", "''"); }
}
