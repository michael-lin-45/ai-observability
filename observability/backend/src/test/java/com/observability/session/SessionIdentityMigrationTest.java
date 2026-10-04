package com.observability.session;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import com.observability.model.ObsMigrationState;
import com.observability.repository.ObsMigrationStateRepository;
import com.observability.repository.SessionRepository;
import com.observability.security.ScopeMigrationCheckpoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1-R06/R07 (design §N.1.2): legacy {@code producer='unknown'} projections are rebuilt only from
 * reliable fact events; unique attribution rebuilds in a transaction, multiple legal producers each
 * keep their own projection, provenance-less or ambiguous rows go to the isolation list and never
 * default to the demo system. Re-runs add nothing. The migration key differs from scope seeding.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.application.name=t4-identity-migration",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
@Import({JacksonAutoConfiguration.class, SessionMaterializer.class, SessionIdentityMigration.class})
class SessionIdentityMigrationTest {

    @Autowired
    private SessionIdentityMigration migration;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SessionRepository sessions;

    @Autowired
    private ObsMigrationStateRepository migrationStates;

    @BeforeEach
    void createJdbcOwnedOutboxTable() throws Exception {
        // The outbox is JDBC-owned, not a JPA entity: this slice must supply its real schema.
        try (var connection = jdbc.getDataSource().getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS reliable_fact_outbox (
                      id BIGINT AUTO_INCREMENT PRIMARY KEY, idempotency_key VARCHAR(128) NOT NULL UNIQUE,
                      payload_sha256 CHAR(64) NOT NULL, safe_payload_json CLOB NOT NULL,
                      system_key VARCHAR(64), status VARCHAR(24) NOT NULL, attempt_count INT NOT NULL DEFAULT 0,
                      next_attempt_at TIMESTAMP NOT NULL, lease_until TIMESTAMP, claim_token VARCHAR(64),
                      last_result VARCHAR(32) NOT NULL, created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL)
                    """);
        }
    }

    @Test
    void uniqueReliableAttributionRebuildsInTransactionAndRemovesTheLegacyShell() {
        legacyShell("mbank-demo", "sid-unique");
        fact("mbank-demo", "p-a", "sid-unique", 1, "TURN_COMPLETED", "{\"tokens\":10}");

        SessionIdentityMigration.MigrationReport report = migration.run();

        assertThat(report.state()).isEqualTo("COMPLETED");
        assertThat(report.rebuiltProjections()).isEqualTo(1);
        assertThat(report.removedLegacyShells()).isEqualTo(1);
        assertThat(report.isolatedSessions()).isZero();
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("mbank-demo", "p-a", "sid-unique"))
                .hasValueSatisfying(session -> {
                    assertThat(session.getTurnCount()).isEqualTo(1);
                    assertThat(session.getTotalTokens()).isEqualTo(10L);
                });
        assertThat(unknownRows("sid-unique")).isZero();
        assertThat(migrationState().getState()).isEqualTo("COMPLETED");
    }

    @Test
    void legalMultiProducerAndCrossSystemCollisionsEachRebuildWithoutCollapsing() {
        legacyShell("mbank-demo", "sid-collide");
        fact("mbank-demo", "p-a", "sid-collide", 1, "TURN_COMPLETED", "{\"tokens\":10}");
        fact("mbank-demo", "p-b", "sid-collide", 1, "TURN_COMPLETED", "{\"tokens\":20}");
        fact("credit-mall-lc", "p-c", "sid-collide", 1, "TURN_COMPLETED", "{\"tokens\":30}");

        SessionIdentityMigration.MigrationReport report = migration.run();

        assertThat(report.state()).isEqualTo("COMPLETED");
        assertThat(report.isolatedSessions()).isZero();
        // multiple legal producers each rebuild their own projection — never collapsed into one
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("mbank-demo", "p-a", "sid-collide")).isPresent();
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("mbank-demo", "p-b", "sid-collide")).isPresent();
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("credit-mall-lc", "p-c", "sid-collide")).isPresent();
        assertThat(unknownRows("sid-collide")).isZero();
    }

    @Test
    void provenancelessAndAmbiguousRowsAreIsolatedAndNeverDefaultToDemo() {
        // no fact events at all: no reliable provenance
        legacyShell("mbank-demo", "sid-no-facts");
        // same producer stamped under two system keys: contradictory evidence
        legacyShell("mbank-demo", "sid-ambiguous");
        fact("mbank-demo", "p-a", "sid-ambiguous", 1, "TURN_COMPLETED", "{\"tokens\":1}");
        fact("jiuwenclaw", "p-a", "sid-ambiguous", 2, "TURN_COMPLETED", "{\"tokens\":2}");

        SessionIdentityMigration.MigrationReport report = migration.run();

        assertThat(report.state()).isEqualTo("FAILED");
        assertThat(report.isolatedSessions()).isEqualTo(2);
        List<SessionIdentityMigration.IsolatedSession> isolated = migration.isolationList();
        assertThat(isolated).extracting(SessionIdentityMigration.IsolatedSession::sessionId)
                .containsExactlyInAnyOrder("sid-no-facts", "sid-ambiguous");
        assertThat(isolated).extracting(SessionIdentityMigration.IsolatedSession::reasonCode)
                .containsExactlyInAnyOrder("NO_RELIABLE_PROVENANCE", "AMBIGUOUS_IDENTITY");
        // the unadjudicated rows are neither rewritten nor assigned to the demo producer
        assertThat(unknownRows("sid-no-facts")).isEqualTo(1);
        assertThat(unknownRows("sid-ambiguous")).isEqualTo(1);
        assertThat(migrationState().getState()).isEqualTo("FAILED");
    }

    @Test
    void rebuildFollowsTheFactStampEvenWhenRegistrationConfigChangedSince() {
        // the fact was stamped mbank-demo at ingest time; the operator later remapped p-x to
        // credit-mall-lc. The migration must not re-guess ownership from the changed config.
        legacyShell("mbank-demo", "sid-stamp");
        jdbc.update("INSERT INTO obs_system_producer (producer, system_key, created_at) VALUES ('p-x', 'credit-mall-lc', ?)",
                Timestamp.from(Instant.now()));
        fact("mbank-demo", "p-x", "sid-stamp", 1, "TURN_COMPLETED", "{\"tokens\":3}");

        SessionIdentityMigration.MigrationReport report = migration.run();

        assertThat(report.state()).isEqualTo("COMPLETED");
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("mbank-demo", "p-x", "sid-stamp")).isPresent();
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("credit-mall-lc", "p-x", "sid-stamp")).isEmpty();
        assertThat(unknownRows("sid-stamp")).isZero();
    }

    @Test
    void secondRunAddsNothingAndKeepsTheFirstBackupSnapshot() {
        legacyShell("mbank-demo", "sid-twice");
        fact("mbank-demo", "p-a", "sid-twice", 1, "TURN_COMPLETED", "{\"tokens\":10}");

        SessionIdentityMigration.MigrationReport first = migration.run();
        assertThat(first.state()).isEqualTo("COMPLETED");
        long sessionRowsAfterFirst = jdbc.queryForObject("SELECT COUNT(*) FROM sessions", Long.class);
        Long firstBackupRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM obs_migration_backup_sessions WHERE session_id = 'sid-twice'", Long.class);
        assertThat(firstBackupRows).isEqualTo(1);

        SessionIdentityMigration.MigrationReport second = migration.run();

        assertThat(second.state()).isEqualTo("COMPLETED");
        assertThat(second.rebuiltProjections()).isZero();
        assertThat(second.removedLegacyShells()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions", Long.class))
                .isEqualTo(sessionRowsAfterFirst);
        // the backup keeps the first (pre-migration) snapshot, it is never refreshed
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM obs_migration_backup_sessions WHERE session_id = 'sid-twice'", Long.class))
                .isEqualTo(1);
    }

    @Test
    void migrationUsesItsOwnStateKeyAndFreezesEvidence() {
        legacyShell("mbank-demo", "sid-evidence");
        fact("mbank-demo", "p-a", "sid-evidence", 1, "TURN_COMPLETED", "{\"tokens\":10}");

        SessionIdentityMigration.MigrationReport report = migration.run();

        // scope seeding and identity migration must never share a migration key (§N.1.2 item 4)
        assertThat(SessionIdentityMigration.MIGRATION_KEY).isNotEqualTo(ScopeMigrationCheckpoint.KEY);
        assertThat(report.factRowsFrozen()).isEqualTo(1);
        assertThat(report.sourceConfigHash()).isNotBlank();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM obs_migration_backup_session_turns", Long.class)).isNotNull();
    }

    private void legacyShell(String systemKey, String sessionId) {
        jdbc.update("INSERT INTO sessions (session_id, system_key, producer, start_time) VALUES (?, ?, 'unknown', ?)",
                sessionId, systemKey, Timestamp.from(Instant.now()));
        jdbc.update("INSERT INTO session_turns (session_id, system_key, producer, turn_id, turn_number, \"timestamp\") "
                        + "VALUES (?, ?, 'unknown', ?, 1, ?)",
                sessionId, systemKey, "turn-" + sessionId, Timestamp.from(Instant.now()));
    }

    @Test
    void literalNullLegacyRowsAreRemovedRatherThanHiddenByReadFallback() throws Exception {
        // DDL on a dedicated connection must not commit the test transaction.
        try (var connection = jdbc.getDataSource().getConnection(); var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE sessions ALTER COLUMN producer DROP NOT NULL");
            statement.execute("ALTER TABLE session_turns ALTER COLUMN producer DROP NOT NULL");
        }
        legacyShell("mbank-demo", "sid-null");
        jdbc.update("UPDATE sessions SET producer = NULL WHERE session_id = 'sid-null'");
        jdbc.update("UPDATE session_turns SET producer = NULL WHERE session_id = 'sid-null'");
        fact("mbank-demo", "p-a", "sid-null", 1, "TURN_COMPLETED", "{\"tokens\":10}");

        var report = migration.run();

        assertThat(report.state()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE session_id = 'sid-null' AND producer IS NULL", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_turns WHERE session_id = 'sid-null' AND producer IS NULL", Long.class)).isZero();
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("mbank-demo", "p-a", "sid-null")).isPresent();
    }

    @Test
    void orphanLegacyTurnWithReliableEvidenceIsRebuiltEvenWithoutSessionShell() {
        legacyShell("mbank-demo", "sid-orphan");
        jdbc.update("DELETE FROM sessions WHERE session_id = 'sid-orphan'");
        fact("mbank-demo", "p-a", "sid-orphan", 1, "TURN_COMPLETED", "{\"tokens\":7}");

        var report = migration.run();

        assertThat(report.state()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_turns WHERE session_id = 'sid-orphan' AND producer = 'unknown'", Long.class)).isZero();
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("mbank-demo", "p-a", "sid-orphan")).isPresent();
    }

    @Test
    void orphanLegacyTurnWithoutEvidenceMustBlockCompletionAndRemainIsolated() {
        legacyShell("mbank-demo", "sid-orphan-no-facts");
        jdbc.update("DELETE FROM sessions WHERE session_id = 'sid-orphan-no-facts'");

        assertThat(migration.run().state()).isEqualTo("FAILED");
        assertThat(migration.isolationList()).extracting(SessionIdentityMigration.IsolatedSession::sessionId)
                .containsExactly("sid-orphan-no-facts");
    }

    @Test
    void blankLegacyProducerCannotBeReportedAsCompletedWithoutReliableRebuild() {
        legacyShell("mbank-demo", "sid-blank");
        jdbc.update("UPDATE sessions SET producer = '  ' WHERE session_id = 'sid-blank'");
        jdbc.update("UPDATE session_turns SET producer = '  ' WHERE session_id = 'sid-blank'");
        fact("mbank-demo", "p-a", "sid-blank", 1, "TURN_COMPLETED", "{\"tokens\":4}");

        migration.run();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions WHERE session_id = 'sid-blank' AND TRIM(producer) = ''", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_turns WHERE session_id = 'sid-blank' AND TRIM(producer) = ''", Long.class)).isZero();
        assertThat(sessions.findBySystemKeyAndProducerAndSessionId("mbank-demo", "p-a", "sid-blank")).isPresent();
    }

    @Test
    void rerunKeepsFrozenFactIdentityAndSourceHashAfterNewEventsAndConfigChanges() {
        fact("mbank-demo", "p-a", "sid-first", 1, "TURN_COMPLETED", "{\"tokens\":2}");
        var first = migration.run();
        fact("mbank-demo", "p-b", "sid-later", 1, "TURN_COMPLETED", "{\"tokens\":3}");
        jdbc.update("INSERT INTO obs_system_producer (producer, system_key, created_at) VALUES ('new-source', 'other', ?)", Timestamp.from(Instant.now()));

        var second = migration.run();

        assertThat(second.factRowsFrozen()).isEqualTo(1);
        assertThat(second.sourceConfigHash()).isEqualTo(first.sourceConfigHash());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_backup_session_fact_events WHERE session_id = 'sid-first'", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_backup_session_fact_events WHERE session_id = 'sid-later'", Long.class)).isZero();
    }

    private void fact(String systemKey, String producer, String sessionId, long sequence,
                      String eventType, String projectionJson) {
        jdbc.update("""
                INSERT INTO session_fact_events
                  (schema_version, event_id, event_type, occurred_at, producer, system_key, session_id,
                   turn_id, sequence_no, safe_projection_json, received_at)
                VALUES ('1.0', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                "ev-" + systemKey + "-" + producer + "-" + sessionId + "-" + sequence,
                eventType, Timestamp.from(Instant.now()), producer, systemKey, sessionId,
                "turn-" + sessionId, sequence, projectionJson, Timestamp.from(Instant.now()));
    }

    private long unknownRows(String sessionId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE session_id = ? AND producer = 'unknown'", Long.class, sessionId);
    }

    private ObsMigrationState migrationState() {
        return migrationStates.findById(SessionIdentityMigration.MIGRATION_KEY).orElseThrow();
    }
}
