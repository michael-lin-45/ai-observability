package com.observability.session;

import java.time.Instant;
import java.util.Map;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two producers that happen to mint the same session id must stay two separate business
 * sessions: the projection boundary carries system, producer and session id together (§N.1.3).
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=session-identity-isolation-slice"
})
@Import({
        com.observability.support.SessionProducerFixture.class,
        JacksonAutoConfiguration.class,
        SessionEventIngestService.class,
        SessionMaterializer.class
})
class SessionIdentityIsolationTest {

    private static final String SHARED_SESSION = "shared-session-id";

    @Autowired
    private SessionEventIngestService ingestService;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionTurnRepository turnRepository;

    @Test
    void eachProducerGetsItsOwnSessionRowForTheSameSessionId() {
        assertThat(ingestService.ingest(event("producer-a", "event-a", 1, "turn-a")).outcome())
                .isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(event("producer-b", "event-b", 1, "turn-b")).outcome())
                .isEqualTo(SessionEventIngestOutcome.ACCEPTED);

        assertThat(sessionRepository.count()).isEqualTo(2);
        assertThat(sessionRepository.findAll())
                .extracting(Session::getProducer)
                .containsExactlyInAnyOrder("producer-a", "producer-b");
    }

    @Test
    void projectingOneProducerNeverErasesAnotherProducersTurns() {
        ingestService.ingest(event("producer-a", "event-a", 1, "turn-a"));
        ingestService.ingest(event("producer-b", "event-b", 1, "turn-b"));
        ingestService.ingest(event("producer-a", "event-a2", 2, "turn-a2"));

        assertThat(turnRepository.count()).isEqualTo(3);
        assertThat(turnRepository.findAll())
                .allSatisfy(turn -> assertThat(turn.getProducer()).isIn("producer-a", "producer-b"));
    }

    private SessionEventIngestRequest event(String producer, String eventId, long sequence, String turnId) {
        return new SessionEventIngestRequest(
                "1.0",
                eventId,
                "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:21:45Z").plusSeconds(sequence),
                producer,
                SHARED_SESSION,
                turnId,
                sequence,
                String.format("%032x", eventId.hashCode() & 0xffffffffL),
                "graph-run-1",
                null,
                "bank.transfer",
                "COMPLETED",
                null,
                Map.of(
                        "input_summary", "查询余额",
                        "output_summary", "余额已返回",
                        "intent", "balance",
                        "duration_ms", 120,
                        "tokens", 32));
    }
}
