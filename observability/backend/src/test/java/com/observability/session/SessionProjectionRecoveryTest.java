package com.observability.session;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.*;

/** Recovery compatibility only; all fixtures are in the slice's isolated H2, never the shared DB. */
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=create-drop",
        "logging.level.org.hibernate.SQL=OFF"})
@Import({JacksonAutoConfiguration.class, SessionMaterializer.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SessionProjectionRecoveryTest {
    private static final Timestamp WHEN = Timestamp.from(Instant.parse("2026-09-10T00:00:00Z"));
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SessionMaterializer materializer;
    SessionProjectionRecovery recovery;

    @BeforeEach void setup() {
        jdbc.update("DELETE FROM session_turns");
        jdbc.update("DELETE FROM sessions");
        jdbc.update("DELETE FROM session_fact_events");
        jdbc.update("DELETE FROM obs_system_producer");
        jdbc.update("DELETE FROM obs_migration_state");
        jdbc.update("INSERT INTO obs_migration_state(migration_key,batch_id,state,evidence_ref,backup_captured) "
                + "VALUES('session-identity-v1','first-snapshot','COMPLETED','original-evidence',true)");
        register("spring", "spring-producer");
        recovery = new SessionProjectionRecovery(jdbc, transactions, materializer::rebuildMissingSession);
    }

    @Test void uniqueFactsChangeOnlyIdentityAndPreserveEveryOtherStoredColumn() {
        legacy("spring", "old");
        fact("spring", "spring-producer", "old", "turn", "{\"output_summary\":\"short fact\"}");
        Map<String,Object> beforeSession = row("sessions");
        Map<String,Object> beforeTurn = row("session_turns");
        var plan = recovery.preview();
        assertThat(plan.sessionUpdates()).isEqualTo(1);
        assertThat(plan.turnUpdates()).isEqualTo(1);
        assertThat(plan.blockers()).isEmpty();
        assertThatCode(() -> recovery.apply("restored-1", plan.fingerprint())).doesNotThrowAnyException();
        assertThat(row("sessions")).containsEntry("producer", "spring-producer");
        assertThat(row("session_turns")).containsEntry("producer", "spring-producer");
        assertThat(withoutIdentity(row("sessions"))).isEqualTo(withoutIdentity(beforeSession));
        assertThat(withoutIdentity(row("session_turns"))).isEqualTo(withoutIdentity(beforeTurn));
        assertThat(jdbc.queryForObject("SELECT safe_projection_json FROM session_fact_events", String.class))
                .isEqualTo("{\"output_summary\":\"short fact\"}");
    }

    @Test void oldCompletedCheckpointDoesNotHideNewlyRestoredRowsOrGetOverwritten() {
        legacy("spring", "appended"); fact("spring", "spring-producer", "appended", "turn", "{}");
        var original = jdbc.queryForMap("SELECT * FROM obs_migration_state WHERE migration_key='session-identity-v1'");
        recovery.apply("after-completed", recovery.preview().fingerprint());
        assertThat(jdbc.queryForMap("SELECT * FROM obs_migration_state WHERE migration_key='session-identity-v1'"))
                .isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT state FROM obs_migration_state WHERE migration_key='session-recovery-v1/after-completed'", String.class))
                .isEqualTo("COMPLETED");
    }

    @Test void secondRunIsNoopButSameBatchCannotHideLaterRestoration() {
        legacy("spring", "one"); fact("spring", "spring-producer", "one", "turn", "{}");
        var first = recovery.preview();
        recovery.apply("same", first.fingerprint());
        var state = jdbc.queryForList("SELECT * FROM obs_migration_state");
        assertThatCode(() -> recovery.apply("same", first.fingerprint())).doesNotThrowAnyException();
        assertThat(jdbc.queryForList("SELECT * FROM obs_migration_state")).isEqualTo(state);
        legacy("spring", "two"); fact("spring", "spring-producer", "two", "turn", "{}");
        assertThatThrownBy(() -> recovery.apply("same", recovery.preview().fingerprint()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("BATCH_ALREADY_USED");
        assertThat(jdbc.queryForObject("SELECT producer FROM sessions WHERE session_id='two'", String.class)).isEqualTo("unknown");
    }

    @Test void noEvidenceBlocksWholeBatchIncludingOtherwiseValidRows() {
        legacy("spring", "good"); fact("spring", "spring-producer", "good", "turn", "{}");
        legacy("spring", "no-facts");
        assertBlockedAndUnchanged("NO_RELIABLE_IDENTITY");
    }

    @Test void multipleRegisteredCandidatesBlockWithoutPickingRecentOrDefault() {
        legacy("spring", "ambiguous");
        fact("spring", "spring-producer", "ambiguous", "turn", "{}");
        register("jiuwen", "native-producer");
        fact("jiuwen", "native-producer", "ambiguous", "turn", "{}");
        assertBlockedAndUnchanged("AMBIGUOUS_IDENTITY");
    }

    @Test void unregisteredCandidateIsNotFilteredAwayToManufactureUniqueness() {
        legacy("spring", "unregistered");
        fact("spring", "spring-producer", "unregistered", "turn", "{}");
        fact("jiuwen", "not-registered", "unregistered", "turn", "{}");
        assertBlockedAndUnchanged("AMBIGUOUS_IDENTITY");
    }

    @Test void registrationMismatchAndTargetCollisionEachBlockWithoutMerging() {
        legacy("spring", "collision"); fact("spring", "spring-producer", "collision", "turn", "{}");
        jdbc.update("INSERT INTO sessions(session_id,system_key,producer,start_time) VALUES('collision','spring','spring-producer',?)", WHEN);
        assertBlockedAndUnchanged("TARGET_CONFLICT");
        jdbc.update("DELETE FROM sessions WHERE producer='spring-producer'");
        jdbc.update("UPDATE obs_system_producer SET system_key='other' WHERE producer='spring-producer'");
        assertBlockedAndUnchanged("REGISTRATION_CONFLICT");
    }

    @Test void changedProjectionOrFactsInvalidateApprovedPreview() {
        legacy("spring", "changed"); fact("spring", "spring-producer", "changed", "turn", "{}");
        String fingerprint = recovery.preview().fingerprint();
        jdbc.update("UPDATE session_turns SET ai_response='restored richer original'");
        assertThatThrownBy(() -> recovery.apply("stale", fingerprint))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("STALE_PREVIEW");
        String secondFingerprint = recovery.preview().fingerprint();
        fact("spring", "spring-producer", "changed", "second-turn", "{}");
        String frozen = secondFingerprint;
        assertThatThrownBy(() -> recovery.apply("stale", frozen))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("STALE_PREVIEW");
        assertThat(jdbc.queryForObject("SELECT producer FROM sessions", String.class)).isEqualTo("unknown");
    }

    @Test void missingParentIsRebuiltFromFactsWithoutRecreatingOrOverwritingAnyTurn() {
        legacy("spring", "orphan"); jdbc.update("DELETE FROM sessions");
        fact("spring", "spring-producer", "orphan", "turn", "{\"output_summary\":\"shorter\",\"tokens\":3}");
        Map<String,Object> original = withoutIdentity(row("session_turns"));
        assertThat(recovery.preview().missingParents()).isEqualTo(1);
        recovery.apply("missing-parent", recovery.preview().fingerprint());
        assertThat(withoutIdentity(row("session_turns"))).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT producer FROM sessions", String.class)).isEqualTo("spring-producer");
        assertThat(jdbc.queryForObject("SELECT total_tokens FROM sessions", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT ai_response FROM session_turns", String.class)).isEqualTo("full historical response");
    }

    @Test void existingParentOnlyEntryPointRefusesToOverwriteHistory() {
        legacy("spring", "parent-exists");
        jdbc.update("UPDATE sessions SET producer='spring-producer'");
        Map<String,Object> original = row("sessions");
        assertThatThrownBy(() -> materializer.rebuildMissingSession(SessionIdentity.of("spring", "spring-producer", "parent-exists")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PARENT_ALREADY_EXISTS");
        assertThat(row("sessions")).isEqualTo(original);
    }

    @Test void parentRebuildFailureRollsBackAllIdentityUpdatesAndAudit() {
        legacy("spring", "good"); fact("spring", "spring-producer", "good", "turn", "{}");
        legacy("spring", "orphan"); jdbc.update("DELETE FROM sessions WHERE session_id='orphan'");
        fact("spring", "spring-producer", "orphan", "turn", "not-json");
        var beforeSessions = jdbc.queryForList("SELECT * FROM sessions ORDER BY id");
        var beforeTurns = jdbc.queryForList("SELECT * FROM session_turns ORDER BY id");
        var reached = new java.util.concurrent.atomic.AtomicBoolean();
        recovery = new SessionProjectionRecovery(jdbc, transactions, identity -> {
            reached.set(true);
            assertThat(jdbc.queryForObject("SELECT producer FROM sessions WHERE session_id='good'", String.class))
                    .isEqualTo("spring-producer");
            materializer.rebuildMissingSession(identity);
        });
        assertThatThrownBy(() -> recovery.apply("rollback", recovery.preview().fingerprint())).isInstanceOf(IllegalStateException.class);
        assertThat(reached).isTrue();
        assertThat(jdbc.queryForList("SELECT * FROM sessions ORDER BY id")).isEqualTo(beforeSessions);
        assertThat(jdbc.queryForList("SELECT * FROM session_turns ORDER BY id")).isEqualTo(beforeTurns);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_state", Long.class)).isEqualTo(1);
    }

    @Test void knownCrossSystemSameIdIsUnchangedAndNeverBecomesCandidateEvidence() {
        legacy("spring", "same-id"); fact("spring", "spring-producer", "same-id", "turn", "{}");
        jdbc.update("INSERT INTO sessions(session_id,system_key,producer,start_time,status) VALUES('same-id','native','native-producer',?,'active')", WHEN);
        var foreign = jdbc.queryForMap("SELECT * FROM sessions WHERE system_key='native'");
        recovery.apply("cross-system", recovery.preview().fingerprint());
        assertThat(jdbc.queryForMap("SELECT * FROM sessions WHERE system_key='native'")).isEqualTo(foreign);
    }

    @Test void badBatchIsRefusedBeforeAnyWrite() {
        legacy("spring", "bad-batch"); fact("spring", "spring-producer", "bad-batch", "turn", "{}");
        assertThatThrownBy(() -> recovery.apply("../bad", recovery.preview().fingerprint())).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("SELECT producer FROM sessions", String.class)).isEqualTo("unknown");
    }

    @Test void singleUnregisteredFactAndConflictingKnownSystemAreNotDefaulted() {
        legacy("spring", "bad-source"); fact("spring", "not-registered", "bad-source", "turn", "{}");
        assertBlockedAndUnchanged("REGISTRATION_CONFLICT");
        register("native", "not-registered");
        jdbc.update("UPDATE session_fact_events SET system_key='native'");
        assertBlockedAndUnchanged("SYSTEM_CONFLICT");
    }

    @Test void targetTurnCollisionDoesNotMergeOrLoseEitherBody() {
        legacy("spring", "turn-collision"); fact("spring", "spring-producer", "turn-collision", "turn", "{}");
        jdbc.update("INSERT INTO session_turns(session_id,system_key,producer,turn_id,turn_number,ai_response,\"timestamp\") "
                + "VALUES('turn-collision','spring','spring-producer','turn',2,'other complete original',?)", WHEN);
        var original = jdbc.queryForList("SELECT * FROM session_turns ORDER BY id");
        assertBlockedAndUnchanged("TARGET_CONFLICT");
        assertThat(jdbc.queryForList("SELECT * FROM session_turns ORDER BY id")).isEqualTo(original);
    }

    @Test void unexpectedChildModificationDuringParentInsertionRollsBackEverything() {
        legacy("spring", "orphan"); jdbc.update("DELETE FROM sessions");
        fact("spring", "spring-producer", "orphan", "turn", "{}");
        var original = row("session_turns");
        recovery = new SessionProjectionRecovery(jdbc, transactions, identity -> {
            materializer.rebuildMissingSession(identity);
            jdbc.update("UPDATE session_turns SET ai_response='accidental overwrite'");
        });
        assertThatThrownBy(() -> recovery.apply("bad-callback", recovery.preview().fingerprint()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("RECOVERY_CONTENT_CHANGED");
        assertThat(row("session_turns")).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sessions", Long.class)).isZero();
    }

    @Test void nullAndBlankProducerUseExactFactsRatherThanReadFallback() {
        legacy("spring", "null-producer");
        jdbc.update("UPDATE sessions SET producer=NULL"); jdbc.update("UPDATE session_turns SET producer='  '");
        fact("spring", "spring-producer", "null-producer", "turn", "{}");
        recovery.apply("nulls", recovery.preview().fingerprint());
        assertThat(jdbc.queryForObject("SELECT producer FROM sessions", String.class)).isEqualTo("spring-producer");
        assertThat(jdbc.queryForObject("SELECT producer FROM session_turns", String.class)).isEqualTo("spring-producer");
    }

    @Test void knownOrphanWithoutReliableParentFactsBlocksAndNeverSynthesizesContent() {
        legacy("spring", "known-orphan"); jdbc.update("DELETE FROM sessions");
        jdbc.update("UPDATE session_turns SET producer='spring-producer'");
        assertBlockedAndUnchanged("NO_RELIABLE_IDENTITY");
    }

    @Test void missingSystemCannotOverwriteKnownSessionProducerAndBlocksWholeBatch() {
        legacy("spring", "good"); fact("spring", "spring-producer", "good", "turn", "{}");
        legacy("UNKNOWN", "bad-session-producer");
        jdbc.update("UPDATE sessions SET producer='other-producer' WHERE session_id='bad-session-producer'");
        fact("spring", "spring-producer", "bad-session-producer", "turn", "{}");
        var turns = jdbc.queryForList("SELECT * FROM session_turns ORDER BY id");
        assertBlockedAndUnchanged("PRODUCER_CONFLICT");
        assertThat(jdbc.queryForList("SELECT * FROM session_turns ORDER BY id")).isEqualTo(turns);
    }

    @Test void missingSystemCannotOverwriteKnownTurnProducerAndBlocksWholeBatch() {
        legacy("UNKNOWN", "bad-turn-producer");
        jdbc.update("UPDATE session_turns SET producer='other-producer'");
        fact("spring", "spring-producer", "bad-turn-producer", "turn", "{}");
        var turns = jdbc.queryForList("SELECT * FROM session_turns ORDER BY id");
        assertBlockedAndUnchanged("PRODUCER_CONFLICT");
        assertThat(jdbc.queryForList("SELECT * FROM session_turns ORDER BY id")).isEqualTo(turns);
    }

    @Test void missingSystemWithSameKnownProducerFillsOnlyMissingAxis() {
        legacy("UNKNOWN", "same-producer");
        jdbc.update("UPDATE sessions SET producer='spring-producer'");
        jdbc.update("UPDATE session_turns SET producer='spring-producer'");
        fact("spring", "spring-producer", "same-producer", "turn", "{}");
        recovery.apply("same-producer", recovery.preview().fingerprint());
        assertThat(jdbc.queryForObject("SELECT system_key FROM sessions", String.class)).isEqualTo("spring");
        assertThat(jdbc.queryForObject("SELECT producer FROM sessions", String.class)).isEqualTo("spring-producer");
        assertThat(jdbc.queryForObject("SELECT system_key FROM session_turns", String.class)).isEqualTo("spring");
        assertThat(jdbc.queryForObject("SELECT producer FROM session_turns", String.class)).isEqualTo("spring-producer");
    }

    private void assertBlockedAndUnchanged(String reason) {
        var before = jdbc.queryForList("SELECT * FROM sessions ORDER BY id");
        var plan = recovery.preview();
        assertThat(plan.blockers()).anyMatch(s -> s.contains(reason));
        assertThatThrownBy(() -> recovery.apply("blocked", plan.fingerprint())).isInstanceOf(IllegalStateException.class).hasMessageContaining("RECOVERY_BLOCKED");
        assertThat(jdbc.queryForList("SELECT * FROM sessions ORDER BY id")).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM obs_migration_state", Long.class)).isEqualTo(1);
    }

    private Map<String,Object> row(String table) { return jdbc.queryForMap("SELECT * FROM " + table); }
    private Map<String,Object> withoutIdentity(Map<String,Object> original) {
        var result = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        result.putAll(original); result.remove("system_key"); result.remove("producer"); return result;
    }
    private void register(String system, String producer) {
        jdbc.update("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES(?,?,?)", producer, system, WHEN);
    }
    private void legacy(String system, String sid) {
        jdbc.update("INSERT INTO sessions(session_id,system_key,producer,start_time,status,total_tokens,satisfaction_reason) "
                + "VALUES(?,?,'unknown',?,'completed',29,'historical feedback')", sid, system, WHEN);
        jdbc.update("INSERT INTO session_turns(session_id,system_key,producer,turn_id,turn_number,user_message,ai_response,status,\"timestamp\",tokens) "
                + "VALUES(?,?,'unknown','turn',1,'historical input','full historical response','completed',?,29)", sid, system, WHEN);
    }
    private void fact(String system, String producer, String sid, String turn, String json) {
        jdbc.update("INSERT INTO session_fact_events(schema_version,event_id,event_type,occurred_at,producer,system_key,session_id,turn_id,sequence_no,safe_projection_json,received_at) "
                + "VALUES('1.0',?,'TURN_COMPLETED',?,?,?,?,?,?,?,?)", UUID.randomUUID().toString(), WHEN, producer, system, sid, turn,
                turn.equals("turn") ? 1 : 2, json, WHEN);
    }
}
