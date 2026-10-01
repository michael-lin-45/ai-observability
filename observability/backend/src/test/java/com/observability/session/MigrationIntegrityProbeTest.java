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
 * The composite-identity migration must fail loudly on colliding legacy rows or a missing unique
 * index; {@code SchemaInitializer} swallows DDL errors with a warning, so it cannot be the gate
 * (design §N.1.2, gray release §N.1.4).
 */
class MigrationIntegrityProbeTest {

    @Test
    void collidingBareSessionIdsFailFastWhenTheFlagIsOn() {
        withSessions("'sess-1','mbank-demo','p-a';'sess-1','openjiuwen','p-b'", true, (probe, unused) ->
                assertThatThrownBy(probe::verifyOrRecord)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("session_id")
                        .hasMessageContaining("uk_sessions_identity"));
    }

    @Test
    void aCleanTablePasses() {
        withSessions("'sess-1','mbank-demo','p-a';'sess-2','openjiuwen','p-b'", true, (probe, unused) ->
                assertThatCode(probe::verifyOrRecord).doesNotThrowAnyException());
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
    void aMissingScopeTableIsReportedByName() {
        withSessions("", true, (probe, jdbc) -> {
            jdbc.execute("DROP TABLE IF EXISTS obs_user_system_scope");
            assertThatThrownBy(probe::verifyOrRecord)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("obs_user_system_scope");
        });
    }

    @Test
    void theSameCollisionIsOnlyCountedWhileTheFlagIsOff() {
        withSessions("'sess-1','mbank-demo','p-a';'sess-1','openjiuwen','p-b'", false, (probe, unused) -> {
            assertThatCode(probe::verifyOrRecord).doesNotThrowAnyException();
            assertThat(probe.verify().collidingSessionIds()).isEqualTo(1L);
            assertThat(probe.verify().faulted()).isTrue();
            assertThat(probe.verify().enforced()).isFalse();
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
                            + "VALUES (" + row + ", CURRENT_TIMESTAMP)");
                }
            }
            assertions.accept(new MigrationIntegrityProbe(jdbc, enforced), jdbc);
        } finally {
            database.shutdown();
        }
    }

}
