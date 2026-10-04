package com.observability.session;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The composite-identity migration gate (design §N.1.2 v1.19): the obsolete "bare session_id
 * collision" criterion is gone — cross-system and multi-producer same-id sessions are legal and
 * must not block startup. The probe fails fast only on real defects: duplicated composite
 * identities, unadjudicated {@code producer='unknown'} legacy rows, a unique index that does not
 * actually cover {@code (system_key, producer, session_id)}, or a missing scope table.
 * {@code SchemaInitializer} swallows DDL errors with a warning, so it cannot be the gate.
 */
class MigrationIntegrityProbeTest {

    @Test
    void legalCrossSystemAndMultiProducerBareIdCollisionsDoNotBlockStartup() {
        withSessions("""
                        'sess-1','mbank-demo','p-a';
                        'sess-1','mbank-demo','p-b';
                        'sess-1','openjiuwen','p-b';
                        'sess-2','credit-mall-lc','p-c'""", true, (probe, unused) -> {
            assertThatCode(probe::verifyOrRecord).doesNotThrowAnyException();
            MigrationIntegrityProbe.Report report = probe.verify();
            assertThat(report.faulted()).isFalse();
            assertThat(report.enforced()).isTrue();
        });
    }

    @Test
    void duplicatedCompositeIdentitiesStillFailFast() {
        // the live unique index makes duplicates impossible; this safety net exists for the
        // half-applied state where SchemaInitializer silently failed to create the index
        withSessions("", true, (probe, jdbc) -> {
            jdbc.execute("DROP INDEX IF EXISTS uk_sessions_identity");
            jdbc.update("INSERT INTO sessions (session_id, system_key, producer, start_time) "
                    + "VALUES ('sess-1','mbank-demo','p-a', CURRENT_TIMESTAMP)");
            jdbc.update("INSERT INTO sessions (session_id, system_key, producer, start_time) "
                    + "VALUES ('sess-1','mbank-demo','p-a', CURRENT_TIMESTAMP)");
            MigrationIntegrityProbe.Report report = probe.verify();
            assertThat(report.tripleDuplicates()).isEqualTo(1);
            assertThatThrownBy(probe::verifyOrRecord)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("uk_sessions_identity");
        });
    }

    @Test
    void unadjudicatedUnknownRowsAreReportedAndBlockStartupWhenEnforced() {
        withSessions("'sess-legacy','mbank-demo','unknown'", true, (probe, unused) -> {
            MigrationIntegrityProbe.Report report = probe.verify();
            assertThat(report.unadjudicatedUnknownRows()).isEqualTo(1);
            assertThatThrownBy(probe::verifyOrRecord)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("unknown");
        });
    }

    @Test
    void theSameDefectOnlyWarnsWhileTheFlagIsOff() {
        withSessions("'sess-legacy','mbank-demo','unknown'", false, (probe, unused) -> {
            assertThatCode(probe::verifyOrRecord).doesNotThrowAnyException();
            assertThat(probe.verify().faulted()).isTrue();
            assertThat(probe.verify().unadjudicatedUnknownRows()).isEqualTo(1);
            assertThat(probe.verify().enforced()).isFalse();
        });
    }

    @Test
    void aMissingUniqueIndexIsReportedAsAHalfAppliedMigration() {
        withSessions("", true, (probe, jdbc) -> {
            jdbc.execute("DROP INDEX IF EXISTS uk_sessions_identity");
            assertThatThrownBy(probe::verifyOrRecord)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("uk_sessions_identity");
        });
    }

    @Test
    void anIndexWithTheWrongColumnsIsNotACompositeIdentityIndex() {
        withSessions("", true, (probe, jdbc) -> {
            jdbc.execute("DROP INDEX IF EXISTS uk_sessions_identity");
            jdbc.execute("CREATE UNIQUE INDEX uk_sessions_identity ON sessions(system_key, session_id)");
            MigrationIntegrityProbe.Report report = probe.verify();
            assertThat(report.uniqueIndexPresent()).isTrue();
            assertThat(report.uniqueIndexCoversIdentity()).isFalse();
            assertThat(report.faulted()).isTrue();
        });
    }

    @Test
    void aMissingScopeTableIsReportedByName() {
        withSessions("", true, (probe, jdbc) -> {
            jdbc.execute("DROP TABLE IF EXISTS obs_user_system_scope");
            assertThatThrownBy(probe::verifyOrRecord)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("obs_user_system_scope");
        });
    }

    private void withSessions(String rows, boolean enforced,
                             java.util.function.BiConsumer<MigrationIntegrityProbe, JdbcTemplate> assertions) {
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        try {
            new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(database);
            JdbcTemplate jdbc = new JdbcTemplate(database);
            jdbc.execute("DELETE FROM sessions");
            for (String row : rows.split(";")) {
                if (!row.isBlank()) {
                    jdbc.update("INSERT INTO sessions (session_id, system_key, producer, start_time) "
                            + "VALUES (" + row.trim() + ", CURRENT_TIMESTAMP)");
                }
            }
            assertions.accept(new MigrationIntegrityProbe(jdbc, enforced), jdbc);
        } finally {
            database.shutdown();
        }
    }

}
