package com.observability.session;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;

import com.observability.ingest.JpaSystemDirectory;
import com.observability.ingest.SystemResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1-R10 (design §N.6): ingest normalizes to one canonical identity — the trimmed
 * {@code (system_key, producer, session_id)} triple must be written identically into the inbox,
 * the fact events and the rebuilt projection. Whitespace variants of the same event are duplicates,
 * not new rows; blank identities stay rejected.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.application.name=t4-canonical-identity",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
@Import({JacksonAutoConfiguration.class, SessionMaterializer.class, SessionEventIngestService.class,
        JpaSystemDirectory.class, SystemResolver.class})
class SessionEventIngestCanonicalIdentityTest {

    @Autowired
    private SessionEventIngestService ingestService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void leadingAndTrailingSpacesBecomeOneCanonicalIdentityEverywhere() {
        registerProducer("p-a", "mbank-demo");

        SessionEventIngestResult result = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "ev-canonical-1", "TURN_COMPLETED", Instant.now(),
                " p-a ", " sid-x ", "turn-1", 1,
                null, null, null, null, "completed", null,
                Map.of("tokens", 10)));

        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        // inbox, facts and projection all carry the canonical trimmed identity
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM session_event_inbox WHERE producer = 'p-a' AND session_id = 'sid-x'",
                Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM session_fact_events WHERE producer = 'p-a' AND session_id = 'sid-x'",
                Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE producer = 'p-a' AND session_id = 'sid-x'",
                Long.class)).isEqualTo(1);
        // no raw untrimmed value leaks into any projection
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM session_fact_events WHERE session_id LIKE '% %'", Long.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE session_id LIKE '% %' OR producer LIKE '% %'",
                Long.class)).isZero();
    }

    @Test
    void whitespaceVariantOfTheSameEventIsADuplicateNotANewRow() {
        registerProducer("p-a", "mbank-demo");

        SessionEventIngestResult first = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "ev-canonical-2", "TURN_COMPLETED", Instant.now(),
                "p-a", "s1", "turn-1", 1,
                null, null, null, null, "completed", null,
                Map.of("tokens", 10)));
        SessionEventIngestResult variant = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "ev-canonical-2", "TURN_COMPLETED", Instant.now(),
                " p-a ", " s1 ", "turn-1", 1,
                null, null, null, null, "completed", null,
                Map.of("tokens", 10)));

        assertThat(first.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(variant.outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM session_fact_events WHERE event_id = 'ev-canonical-2'", Long.class))
                .isEqualTo(1);
    }

    @Test
    void blankIdentitiesAreStillRejected() {
        SessionEventIngestResult blankProducer = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "ev-canonical-3", "TURN_COMPLETED", Instant.now(),
                "   ", "s2", "turn-1", 1,
                null, null, null, null, "completed", null, Map.of()));
        SessionEventIngestResult blankSession = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "ev-canonical-4", "TURN_COMPLETED", Instant.now(),
                "p-a", "   ", "turn-1", 1,
                null, null, null, null, "completed", null, Map.of()));

        assertThat(blankProducer.outcome()).isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(blankSession.outcome()).isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM session_fact_events", Long.class)).isZero();
    }

    @Test
    void appendedRealEventsDropTheStaleUnknownShellProjection() {
        registerProducer("p-a", "mbank-demo");
        // a legacy shell: written by the pre-composite-identity upsert path, no fact events
        jdbc.update("INSERT INTO sessions (session_id, system_key, producer, start_time) "
                + "VALUES ('sid-shell', 'mbank-demo', 'unknown', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO session_turns (session_id, system_key, producer, turn_id, turn_number, \"timestamp\") "
                + "VALUES ('sid-shell', 'mbank-demo', 'unknown', 'turn-shell', 1, CURRENT_TIMESTAMP)");

        SessionEventIngestResult result = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "ev-shell-1", "TURN_COMPLETED", Instant.now(),
                "p-a", "sid-shell", "turn-real", 1,
                null, null, null, null, "completed", null,
                Map.of("tokens", 7)));

        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        // the real projection exists and the legacy unknown shell is gone (§N.1.2 item 5)
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE session_id = 'sid-shell' AND producer = 'p-a'",
                Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE session_id = 'sid-shell' AND producer = 'unknown'",
                Long.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM session_turns WHERE session_id = 'sid-shell' AND producer = 'unknown'",
                Long.class)).isZero();
    }

    @Test
    void anUnknownIdentityWithItsOwnFactsIsNotAShellAndIsKept() {
        registerProducer("p-a", "mbank-demo");
        // 'unknown' here is backed by real fact events: it is a genuine identity, not a shell
        jdbc.update("INSERT INTO sessions (session_id, system_key, producer, start_time) "
                + "VALUES ('sid-factshell', 'mbank-demo', 'unknown', CURRENT_TIMESTAMP)");
        jdbc.update("""
                INSERT INTO session_fact_events
                  (schema_version, event_id, event_type, occurred_at, producer, system_key, session_id,
                   turn_id, sequence_no, safe_projection_json, received_at)
                VALUES ('1.0', 'ev-unknown-1', 'TURN_COMPLETED', CURRENT_TIMESTAMP, 'unknown', 'mbank-demo',
                        'sid-factshell', 'turn-u', 1, '{"tokens":1}', CURRENT_TIMESTAMP)
                """);

        ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "ev-factshell-1", "TURN_COMPLETED", Instant.now(),
                "p-a", "sid-factshell", "turn-real", 1,
                null, null, null, null, "completed", null,
                Map.of("tokens", 7)));

        // both identities keep their own projections — no silent deletion of a fact-backed row
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE session_id = 'sid-factshell' AND producer = 'p-a'",
                Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE session_id = 'sid-factshell' AND producer = 'unknown'",
                Long.class)).isEqualTo(1);
    }

    private void registerProducer(String producer, String systemKey) {
        jdbc.update("INSERT INTO obs_system_producer (producer, system_key, created_at) VALUES (?, ?, ?)",
                producer, systemKey, Timestamp.from(Instant.now()));
    }
}
