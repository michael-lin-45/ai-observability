package com.observability.session;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/** P161 receiver behavior; owned in-memory storage, never the shared durable database. */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF", "composite-identity.enabled=true"
})
@Import({JacksonAutoConfiguration.class, SessionEventIngestService.class,
        SessionMaterializer.class, SessionInputTurnContractTest.Directory.class})
class SessionInputTurnContractTest {
    @Autowired SessionEventIngestService ingest;
    @Autowired SessionMaterializer materializer;
    @Autowired SessionFactEventRepository facts;
    @Autowired SessionInboxEventRepository inbox;
    @Autowired SessionEventQuarantineRepository quarantine;
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;
    @Autowired jakarta.persistence.EntityManager entityManager;

    @TestConfiguration
    static class Directory {
        @Bean SystemResolver resolver() {
            return new SystemResolver(new SystemDirectory() {
                public List<RegisteredSystem> systems() { return List.of(); }
                public Optional<String> systemKeyForProducer(String producer) {
                    return "p161-owner".equals(producer) ? Optional.of("p161-bank") : Optional.empty();
                }
            });
        }
    }

    @Test
    void waitingInputPersistsWithoutGraphAndWithRegisteredIdentity() {
        var result = ingest.ingest(waiting(1, "turn-first"));
        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(facts.findAll()).singleElement().satisfies(fact -> {
            assertThat(fact.getSystemKey()).isEqualTo("p161-bank");
            assertThat(fact.getGraphRunId()).isNull();
            assertThat(fact.getSafeProjectionJson()).contains("\"outcome_reason\":\"WAITING_USER\"");
        });
        assertThat(sessions.findAll()).singleElement().satisfies(session -> {
            assertThat(session.getStatus()).isEqualTo("waiting_user");
            assertThat(session.getTurnCount()).isEqualTo(1);
        });
        assertThat(turns.findAll()).singleElement().satisfies(turn -> {
            assertThat(turn.getStatus()).isEqualTo("waiting_user");
            assertThat(turn.getAiResponse()).isEqualTo("请选择一张卡");
            assertThat(turn.getTokens()).isNull();
        });
        assertThat(unknownSessions()).isZero();
    }

    @Test
    void unknownOwnerIsRejectedBeforeAnySessionOrFactIsCreated() {
        var base = waiting(1, "turn-first");
        var unknown = new SessionEventIngestRequest("1.1", base.eventId(), base.eventType(), base.occurredAt(),
                "unregistered-owner", base.sessionId(), base.turnId(), 1, null, null, null, null,
                base.status(), null, base.safeProjection());
        assertThat(ingest.ingest(unknown).outcome()).isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(facts.count()).isZero();
        assertThat(inbox.count()).isZero();
        assertThat(sessions.count()).isZero();
        assertThat(unknownSessions()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.10", "1.2", "2.0"})
    void unknownVersionQuarantineDoesNotCreateUnknownSession(String schema) {
        var original = waiting(1, "turn-first");
        var future = copy(original, schema, original.eventId(), original.eventType(), original.status(),
                original.sequence(), original.turnId(), original.safeProjection());
        long before = unknownSessions();
        assertThat(ingest.ingest(future).outcome()).isEqualTo(SessionEventIngestOutcome.UNSUPPORTED_SCHEMA);
        assertThat(quarantine.count()).isEqualTo(1);
        assertThat(facts.count()).isZero();
        assertThat(sessions.count()).isZero();
        assertThat(unknownSessions()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "turn", "reason", "status", "cancel", "unknown-type", "projection"})
    void invalidNewContractIsRejectedBeforeProjection(String mutation) {
        var base = waiting(1, "turn-first");
        var bad = switch (mutation) {
            case "id" -> copy(base, "1.1", "evt_" + base.eventId().substring(4), base.eventType(), base.status(), 1, base.turnId(), base.safeProjection());
            case "turn" -> copy(base, "1.1", base.eventId(), base.eventType(), base.status(), 1, null, base.safeProjection());
            case "reason" -> copy(base, "1.1", base.eventId(), base.eventType(), base.status(), 1, base.turnId(), Map.of("output_summary", "请稍候"));
            case "status" -> copy(base, "1.1", base.eventId(), base.eventType(), "COMPLETED", 1, base.turnId(), base.safeProjection());
            case "cancel" -> copy(base, "1.1", base.eventId(), "SESSION_CANCELLED", "CANCELLED", 1, base.turnId(), Map.of());
            case "unknown-type" -> copy(base, "1.1", base.eventId(), "TURN_INVENTED", "COMPLETED", 1, base.turnId(), Map.of());
            default -> copy(base, "1.1", base.eventId(), base.eventType(), base.status(), 1, base.turnId(), Map.of("invented", "x", "outcome_reason", "WAITING_USER"));
        };
        assertThat(ingest.ingest(bad).outcome()).isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(facts.count()).isZero();
        assertThat(sessions.count()).isZero();
        assertThat(unknownSessions()).isZero();
    }

    @Test
    void sameNormalizedEnvelopeIsDuplicateRegardlessOfProjectionKeyOrderAndNumericScale() {
        var first = event("1.1", 1, "turn-first", "TURN_COMPLETED", "COMPLETED",
                Map.of("duration_ms", 12, "output_summary", "已展示"));
        assertThat(ingest.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        var reverse = new LinkedHashMap<String, Object>();
        reverse.put("output_summary", "已展示");
        reverse.put("duration_ms", new BigDecimal("12.0"));
        var second = copy(first, "1.1", first.eventId(), first.eventType(), first.status(), 1, first.turnId(), reverse);
        assertThat(ingest.ingest(second).outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);
        assertThat(facts.count()).isEqualTo(1);
        assertThat(turns.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"projection", "sequence", "time", "type", "turn"})
    void sameIdWithDifferentNormalizedEnvelopeReturns409AndPreservesOriginal(String mutation) {
        var first = waiting(1, "turn-first");
        assertThat(ingest.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        var changed = switch (mutation) {
            case "projection" -> copy(first, "1.1", first.eventId(), first.eventType(), first.status(), 1, first.turnId(), Map.of("outcome_reason", "WAITING_USER", "output_summary", "另一追问"));
            case "sequence" -> copy(first, "1.1", first.eventId(), first.eventType(), first.status(), 2, first.turnId(), first.safeProjection());
            case "type" -> copy(first, "1.1", first.eventId(), "TURN_COMPLETED", "COMPLETED", 1, first.turnId(), Map.of());
            case "turn" -> copy(first, "1.1", first.eventId(), first.eventType(), first.status(), 1, "turn-other", first.safeProjection());
            default -> new SessionEventIngestRequest("1.1", first.eventId(), first.eventType(), first.occurredAt().plusSeconds(1), first.producer(), first.sessionId(), first.turnId(), 1, null, null, null, null, first.status(), null, first.safeProjection());
        };
        assertConflict(ingest.ingest(changed));
        assertThat(facts.count()).isEqualTo(1);
        assertThat(turns.findAll()).singleElement().extracting(turn -> turn.getAiResponse()).isEqualTo("请选择一张卡");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void legacyCancellationAndNewSettlementCannotMasqueradeAsDuplicates(boolean cancellationFirst) {
        var waiting = waiting(1, "turn-first");
        var cancelled = copy(waiting, "1.0", waiting.eventId(), "SESSION_CANCELLED", "CANCELLED", 1, waiting.turnId(), Map.of());
        var first = cancellationFirst ? cancelled : waiting;
        var second = cancellationFirst ? waiting : cancelled;
        assertThat(ingest.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertConflict(ingest.ingest(second));
        assertThat(facts.count()).isEqualTo(1);
    }

    @Test
    void secondSettlementCannotOverwriteWaitingEvenWithAnotherIdAndSequence() {
        assertThat(ingest.ingest(waiting(1, "turn-first")).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertConflict(ingest.ingest(event("1.1", 2, "turn-first", "TURN_COMPLETED", "COMPLETED", Map.of())));
        assertThat(facts.count()).isEqualTo(1);
        assertThat(turns.findAll()).singleElement().extracting(turn -> turn.getStatus()).isEqualTo("waiting_user");
    }

    @Test
    void legacyErrorDoesNotStickToNewWaitingAndNextInputDoesNotOverwritePreviousTurn() {
        ingest.ingest(event("1.0", 1, "turn-old", "TURN_FAILED", "FAILED", Map.of()));
        assertThat(ingest.ingest(waiting(2, "turn-wait")).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(sessions.findAll()).singleElement().extracting(session -> session.getStatus()).isEqualTo("waiting_user");
        assertThat(ingest.ingest(event("1.1", 3, "turn-next", "TURN_COMPLETED", "COMPLETED", Map.of())).outcome())
                .isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(turns.findBySessionIdOrderByTurnNumberAsc("p161-session"))
                .extracting(turn -> turn.getStatus()).containsExactly("failed", "waiting_user", "completed");
        assertThat(sessions.findAll()).singleElement().extracting(session -> session.getStatus()).isEqualTo("completed");
        materializer.rebuild(SessionIdentity.of("p161-bank", "p161-owner", "p161-session"));
        assertThat(turns.count()).isEqualTo(3);
    }

    @Test
    void lateLegacyStartedDoesNotReopenSettledNewWaiting() {
        assertThat(ingest.ingest(waiting(1, "turn-first")).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        ingest.ingest(event("1.0", 2, "turn-first", "TURN_STARTED", "ACTIVE", Map.of()));
        assertThat(turns.findAll()).singleElement().extracting(turn -> turn.getStatus()).isEqualTo("waiting_user");
    }

    @Test
    void sourceRollbackLegacyNextInputCanCompleteMixedVersionSession() {
        assertThat(ingest.ingest(waiting(1, "turn-first")).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingest.ingest(event("1.0", 2, "turn-after-rollback", "TURN_COMPLETED", "COMPLETED", Map.of())).outcome())
                .isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(sessions.findAll()).singleElement().extracting(session -> session.getStatus()).isEqualTo("completed");
        assertThat(turns.findBySessionIdOrderByTurnNumberAsc("p161-session"))
                .extracting(turn -> turn.getStatus()).containsExactly("waiting_user", "completed");
    }

    @Test
    void cancelledInputDoesNotBlockDifferentNewInputButGlobalCancelRemainsProtected() {
        ingest.ingest(event("1.0", 1, "turn-cancelled", "SESSION_CANCELLED", "CANCELLED", Map.of()));
        assertThat(ingest.ingest(waiting(2, "turn-new")).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(sessions.findAll()).singleElement().extracting(session -> session.getStatus()).isEqualTo("waiting_user");
        var globalCancel = event("1.0", 3, null, "SESSION_CANCELLED", "CANCELLED", Map.of());
        assertThat(ingest.ingest(globalCancel).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        ingest.ingest(event("1.1", 4, "turn-later", "TURN_COMPLETED", "COMPLETED", Map.of()));
        assertThat(sessions.findAll()).singleElement().extracting(session -> session.getStatus()).isEqualTo("cancelled");
    }

    @Test
    void sameIdChangedTraceAssociationIsAConflict() {
        var first = waiting(1, "turn-first");
        assertThat(ingest.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        var trace = new SessionEventIngestRequest("1.1", first.eventId(), first.eventType(), first.occurredAt(),
                first.producer(), first.sessionId(), first.turnId(), 1, "a".repeat(32), null, null, null,
                first.status(), null, first.safeProjection());
        assertConflict(ingest.ingest(trace));
    }

    @Test
    void contentConflictDoesNotCollapseExplicitNullProjectionIntoAnAbsentKey() {
        var first = waiting(1, "turn-first");
        assertThat(ingest.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        var withNull = new LinkedHashMap<>(first.safeProjection());
        withNull.put("confidence", null);
        assertConflict(ingest.ingest(copy(first, "1.1", first.eventId(), first.eventType(), first.status(), 1,
                first.turnId(), withNull)));
    }

    @Test
    void acceptedEnvelopeRemainsDuplicateAfterDatabaseRoundTripAtSubMicrosecondInputPrecision() {
        var original = waiting(1, "turn-precision");
        var precise = new SessionEventIngestRequest("1.1", original.eventId(), original.eventType(),
                Instant.parse("2026-10-18T01:00:00.123456789Z"), original.producer(), original.sessionId(),
                original.turnId(), 1, null, null, null, null, original.status(), null, original.safeProjection());
        assertThat(ingest.ingest(precise).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        entityManager.flush();
        entityManager.clear();
        assertThat(ingest.ingest(precise).outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);
        assertThat(facts.count()).isEqualTo(1);
    }

    @Test
    void outOfOrderInputSettlementsRebuildBySequenceNotTimestamp() {
        ingest.ingest(event("1.1", 3, "turn-three", "TURN_COMPLETED", "COMPLETED", Map.of()));
        ingest.ingest(waiting(1, "turn-one"));
        ingest.ingest(waiting(2, "turn-two"));
        materializer.rebuild(SessionIdentity.of("p161-bank", "p161-owner", "p161-session"));
        materializer.rebuild(SessionIdentity.of("p161-bank", "p161-owner", "p161-session"));
        assertThat(turns.findBySessionIdOrderByTurnNumberAsc("p161-session"))
                .extracting(turn -> turn.getTurnId()).containsExactly("turn-one", "turn-two", "turn-three");
        assertThat(sessions.findAll()).singleElement().extracting(session -> session.getStatus()).isEqualTo("completed");
    }

    private long unknownSessions() {
        return sessions.findAll().stream().filter(session -> "UNKNOWN".equals(session.getSystemKey())).count();
    }

    private static void assertConflict(SessionEventIngestResult result) {
        assertThat(SessionEventHttpResponses.forOutcome(result).getStatusCode().value()).isEqualTo(409);
        assertThat(result.outcome()).isNotEqualTo(SessionEventIngestOutcome.DUPLICATE);
    }

    private static SessionEventIngestRequest waiting(long sequence, String turn) {
        return event("1.1", sequence, turn, "TURN_WAITING_USER", "WAITING_USER",
                Map.of("outcome_reason", "WAITING_USER", "input_summary", "查余额", "output_summary", "请选择一张卡"));
    }

    private static SessionEventIngestRequest event(String schema, long sequence, String turn, String type,
            String status, Map<String, Object> projection) {
        return new SessionEventIngestRequest(schema, String.format("%064x", sequence), type,
                Instant.parse("2026-10-18T03:00:00Z").minusSeconds(sequence), "p161-owner", "p161-session",
                turn, sequence, null, null, null, null, status, null, projection);
    }

    private static SessionEventIngestRequest copy(SessionEventIngestRequest base, String schema, String id,
            String type, String status, long sequence, String turn, Map<String, Object> projection) {
        return new SessionEventIngestRequest(schema, id, type, base.occurredAt(), base.producer(), base.sessionId(),
                turn, sequence, base.traceId(), base.graphRunId(), base.resumeOfGraphRunId(), base.graphId(),
                status, base.payloadRef(), projection);
    }
}
