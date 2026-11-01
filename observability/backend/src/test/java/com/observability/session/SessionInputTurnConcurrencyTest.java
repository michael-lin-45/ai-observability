package com.observability.session;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false", "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=p161-concurrent-physical-transactions"})
@Import({JacksonAutoConfiguration.class, SessionEventIngestService.class, SessionMaterializer.class,
        SessionInputTurnContractTest.Directory.class})
class SessionInputTurnConcurrencyTest {
    @Autowired SessionEventIngestService ingest;
    @Autowired SessionFactEventRepository facts;

    @Test
    void equalIdEqualEnvelopeRacesToOneAcceptedAndOneDuplicate() throws Exception {
        var event = event("a", "race-equal", 1, "TURN_WAITING_USER");
        var results = race(event, event);
        assertThat(results).extracting(SessionEventIngestResult::outcome)
                .containsExactlyInAnyOrder(SessionEventIngestOutcome.ACCEPTED, SessionEventIngestOutcome.DUPLICATE);
        assertThat(facts.findBySessionIdOrderBySequenceNoAsc("race-equal")).hasSize(1);
    }

    @Test
    void equalIdDifferentEnvelopeRacesToConflictWithoutOverwritingWinner() throws Exception {
        var results = race(event("b", "race-content", 1, "TURN_WAITING_USER"),
                event("b", "race-content", 1, "TURN_COMPLETED"));
        assertThat(results).extracting(SessionEventIngestResult::outcome)
                .containsExactlyInAnyOrder(SessionEventIngestOutcome.ACCEPTED, SessionEventIngestOutcome.EVENT_CONFLICT);
        assertThat(facts.findBySessionIdOrderBySequenceNoAsc("race-content")).hasSize(1);
    }

    @Test
    void sameIdDifferentSessionsUsesDatabaseRaceCompensationAndStillComparesContent() throws Exception {
        var results = race(event("c", "race-global-left", 1, "TURN_WAITING_USER"),
                event("c", "race-global-right", 1, "TURN_WAITING_USER"));
        assertThat(results).extracting(SessionEventIngestResult::outcome)
                .containsExactlyInAnyOrder(SessionEventIngestOutcome.ACCEPTED, SessionEventIngestOutcome.EVENT_CONFLICT);
        assertThat(facts.findByProducerAndEventId("p161-owner", "c".repeat(64))).isPresent();
        assertThat(facts.findBySessionIdOrderBySequenceNoAsc("race-global-left").size()
                + facts.findBySessionIdOrderBySequenceNoAsc("race-global-right").size()).isEqualTo(1);
    }

    private List<SessionEventIngestResult> race(SessionEventIngestRequest left, SessionEventIngestRequest right)
            throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var a = pool.submit(() -> { start.await(); return ingest.ingest(left); });
            var b = pool.submit(() -> { start.await(); return ingest.ingest(right); });
            start.countDown();
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static SessionEventIngestRequest event(String id, String session, long sequence, String type) {
        boolean waiting = "TURN_WAITING_USER".equals(type);
        return new SessionEventIngestRequest("1.1", id.repeat(64), type, Instant.parse("2026-10-18T01:00:00Z"),
                "p161-owner", session, "turn-race", sequence, null, null, null, null,
                waiting ? "WAITING_USER" : "COMPLETED", null,
                waiting ? Map.of("outcome_reason", "WAITING_USER") : Map.of());
    }
}
