package com.observability.session;

import java.time.Instant;
import java.util.Map;

import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=session-ingest-service-slice"
})
@Import({
        JacksonAutoConfiguration.class,
        SessionEventIngestService.class,
        SessionMaterializer.class
})
class SessionEventIngestServiceTest {

    @Autowired
    private SessionEventIngestService ingestService;

    @Autowired
    private SessionMaterializer materializer;

    @Autowired
    private SessionInboxEventRepository inboxRepository;

    @Autowired
    private SessionFactEventRepository factRepository;

    @Autowired
    private SessionEventQuarantineRepository quarantineRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionTurnRepository turnRepository;

    @org.springframework.boot.test.context.TestConfiguration
    static class PresentationOwnerDirectory {
        @org.springframework.context.annotation.Bean
        com.observability.ingest.SystemResolver resolver() {
            return new com.observability.ingest.SystemResolver(new com.observability.ingest.SystemDirectory() {
                public java.util.List<com.observability.ingest.RegisteredSystem> systems() { return java.util.List.of(); }
                public java.util.Optional<String> systemKeyForProducer(String producer) {
                    if ("jiuwenclaw".equals(producer)) return java.util.Optional.of("jiuwenclaw");
                    if ("mobile-ai-bank-agent".equals(producer)) return java.util.Optional.of("mbank-demo");
                    return java.util.Optional.empty();
                }
            });
        }
    }

    @Test
    void governedPresentationIsAcceptedOn11AndRejectedOtherwise() {
        var presentation = Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", java.util.List.of(
                        Map.of("kind", "THINK", "offset_ms", 40, "summary", "已收到独立思考事件"),
                        Map.of("kind", "BODY", "offset_ms", 150)),
                "truncated", false);
        SessionEventIngestRequest valid = new SessionEventIngestRequest(
                "1.1", String.format("%064x", 0xA1L), "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:30:00Z"), "jiuwenclaw", "session-presentation",
                "turn-presentation", 1, "4bf92f3577b34da6a3ce929d0e0e4736", null, null,
                null, "COMPLETED", null,
                new java.util.LinkedHashMap<>(Map.of("output_summary", "完成", "presentation", presentation)));
        var accepted = ingestService.ingest(valid);
        assertThat(accepted.outcome()).as(accepted.reasonCode()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);

        SessionEventIngestRequest legacy = new SessionEventIngestRequest(
                "1.0", String.format("%064x", 0xA2L), "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:30:01Z"), "jiuwenclaw", "session-presentation",
                "turn-presentation", 2, "4bf92f3577b34da6a3ce929d0e0e4736", null, null,
                null, "COMPLETED", null,
                new java.util.LinkedHashMap<>(Map.of("presentation", presentation)));
        assertThat(ingestService.ingest(legacy).reasonCode())
                .isEqualTo("SAFE_PROJECTION_FIELD_NOT_ALLOWED");

        var leak = new java.util.LinkedHashMap<String, Object>(Map.of(
                "schema_version", "1", "capture_state", "CAPTURED",
                "segments", java.util.List.of(Map.of("kind", "THINK", "offset_ms", 1,
                        "summary", "已收到独立思考事件", "reasoning", "leak")),
                "truncated", false));
        SessionEventIngestRequest invalid = new SessionEventIngestRequest(
                "1.1", String.format("%064x", 0xA3L), "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:30:02Z"), "jiuwenclaw", "session-presentation",
                "turn-presentation", 3, "4bf92f3577b34da6a3ce929d0e0e4736", null, null,
                null, "COMPLETED", null,
                new java.util.LinkedHashMap<>(Map.of("presentation", leak)));
        assertThat(ingestService.ingest(invalid).reasonCode()).isEqualTo("PRESENTATION_INVALID");
    }

    @Test
    void duplicateEventIsAcknowledgedWithoutDuplicatingFactsOrReadModels() {
        SessionEventIngestRequest request = event(
                "event-1",
                1,
                "TURN_COMPLETED",
                "turn-1",
                Map.of(
                        "input_summary", "向尾号 1234 转账",
                        "output_summary", "转账完成",
                        "intent", "transfer",
                        "duration_ms", 320,
                        "tokens", 88));

        SessionEventIngestResult first = ingestService.ingest(request);
        SessionEventIngestResult duplicate = ingestService.ingest(request);

        assertThat(first.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(duplicate.outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);
        assertThat(inboxRepository.count()).isEqualTo(1);
        assertThat(factRepository.count()).isEqualTo(1);
        assertThat(sessionRepository.count()).isEqualTo(1);
        assertThat(turnRepository.count()).isEqualTo(1);
    }

    @Test
    void graphEventWithSensitiveIdentityIsRejectedBeforeInboxOrFactPersistence() {
        SessionEventIngestResult result = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "sensitive-graph-event", "GRAPH_RUN_COMPLETED",
                Instant.parse("2026-08-25T03:21:45Z"), "mobile-ai-bank-agent", "session-sensitive",
                "turn-sensitive", 1, "4bf92f3577b34da6a3ce929d0e0e4736", "13800138000", null,
                "bank.transfer", "COMPLETED", null, Map.of()));
        SessionEventIngestResult sensitiveResume = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "sensitive-resume-event", "GRAPH_RUN_COMPLETED",
                Instant.parse("2026-08-25T03:21:46Z"), "mobile-ai-bank-agent", "session-sensitive",
                "turn-sensitive", 2, "4bf92f3577b34da6a3ce929d0e0e4736", "run-safe", "110101199001011234",
                "bank.transfer", "COMPLETED", null, Map.of()));
        SessionEventIngestResult sensitiveGraph = ingestService.ingest(new SessionEventIngestRequest(
                "1.0", "sensitive-graph-id-event", "GRAPH_RUN_COMPLETED",
                Instant.parse("2026-08-25T03:21:47Z"), "mobile-ai-bank-agent", "session-sensitive",
                "turn-sensitive", 3, "4bf92f3577b34da6a3ce929d0e0e4736", "run-safe", null,
                "138****8000", "COMPLETED", null, Map.of()));

        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(result.reasonCode()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE");
        assertThat(sensitiveResume.reasonCode()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE");
        assertThat(sensitiveGraph.reasonCode()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE");
        assertThat(inboxRepository.count()).isZero();
        assertThat(factRepository.count()).isZero();
        assertThat(sessionRepository.count()).isZero();
    }

    @Test
    void missingConfidenceRemainsNullInsteadOfBecomingFabricatedZero() {
        ingestService.ingest(event(
                "event-without-confidence",
                1,
                "TURN_COMPLETED",
                "turn-without-confidence",
                Map.of("intent", "wealth", "duration_ms", 320)));

        SessionTurn turn = turnRepository.findBySessionIdOrderByTurnNumberAsc("session-ordered").get(0);

        assertThat(turn.getConfidence()).isNull();
    }

    @Test
    void outOfOrderEventsAreRebuiltIntoSequenceOrder() {
        ingestService.ingest(event(
                "event-3",
                3,
                "TURN_COMPLETED",
                "turn-1",
                Map.of(
                        "output_summary", "需要短信确认",
                        "intent", "transfer",
                        "duration_ms", 860,
                        "tokens", 128)));
        ingestService.ingest(event(
                "event-2",
                2,
                "TURN_STARTED",
                "turn-1",
                Map.of("input_summary", "向尾号 1234 转账")));
        ingestService.ingest(new SessionEventIngestRequest(
                "1.0",
                "event-1",
                "SESSION_STARTED",
                Instant.parse("2026-08-25T03:21:40Z"),
                "mobile-ai-bank-agent",
                "session-ordered",
                null,
                1,
                null,
                null,
                null,
                "bank.chat",
                "ACTIVE",
                null,
                Map.of("channel", "mobile_bank", "user_id_token", "tok_u_7")));

        Session session = sessionRepository.findBySessionId("session-ordered").orElseThrow();
        SessionTurn turn = turnRepository.findBySessionIdOrderByTurnNumberAsc("session-ordered").get(0);

        assertThat(session.getTurnCount()).isEqualTo(1);
        assertThat(session.getStartTime()).isEqualTo(Instant.parse("2026-08-25T03:21:40Z"));
        assertThat(session.getIntentFlow()).isEqualTo("transfer");
        assertThat(turn.getTurnId()).isEqualTo("turn-1");
        assertThat(turn.getTurnNumber()).isEqualTo(1);
        assertThat(turn.getSequenceNo()).isEqualTo(3);
        assertThat(turn.getUserMessage()).isEqualTo("向尾号 1234 转账");
        assertThat(turn.getAiResponse()).isEqualTo("需要短信确认");
    }

    @Test
    void unsupportedSchemaIsQuarantinedWithoutCreatingAReplayFact() {
        SessionEventIngestRequest request = new SessionEventIngestRequest(
                "2.0",
                "future-event",
                "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:21:45Z"),
                "future-producer",
                "session-future",
                "turn-1",
                1,
                null,
                null,
                null,
                "bank.transfer",
                "COMPLETED",
                null,
                Map.of("opaque_future_field", "must-not-be-materialized"));

        SessionEventIngestResult result = ingestService.ingest(request);

        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.UNSUPPORTED_SCHEMA);
        assertThat(quarantineRepository.count()).isEqualTo(1);
        assertThat(factRepository.count()).isZero();
        assertThat(sessionRepository.count()).isZero();
    }

    @Test
    void aDifferentEventCannotTakeAnAlreadyOwnedProducerSessionSequence() {
        ingestService.ingest(event(
                "sequence-owner",
                1,
                "TURN_COMPLETED",
                "turn-owner",
                Map.of("intent", "transfer")));

        SessionEventIngestResult conflict = ingestService.ingest(event(
                "sequence-contender",
                1,
                "TURN_COMPLETED",
                "turn-contender",
                Map.of("intent", "balance")));

        assertThat(conflict.outcome()).isEqualTo(SessionEventIngestOutcome.SEQUENCE_CONFLICT);
        assertThat(inboxRepository.count()).isEqualTo(1);
        assertThat(factRepository.count()).isEqualTo(1);
    }

    @Test
    void rebuildRestoresTheReadModelFromAppendOnlyFacts() {
        ingestService.ingest(event(
                "event-rebuild",
                1,
                "TURN_COMPLETED",
                "turn-rebuild",
                Map.of(
                        "input_summary", "查询余额",
                        "output_summary", "余额已展示",
                        "intent", "balance",
                        "tokens", 21)));
        Session damaged = sessionRepository.findBySessionId("session-ordered").orElseThrow();
        damaged.setTurnCount(99);
        damaged.setIntentFlow("corrupted");
        sessionRepository.saveAndFlush(damaged);

        materializer.rebuild(SessionIdentity.of("mbank-demo", "mobile-ai-bank-agent", "session-ordered"));

        Session restored = sessionRepository.findBySessionId("session-ordered").orElseThrow();
        assertThat(restored.getTurnCount()).isEqualTo(1);
        assertThat(restored.getIntentFlow()).isEqualTo("balance");
        assertThat(turnRepository.findBySessionIdOrderByTurnNumberAsc("session-ordered"))
                .singleElement()
                .extracting(SessionTurn::getTurnId)
                .isEqualTo("turn-rebuild");
    }

    @Test
    void missingTokensAndDurationStayNullInsteadOfMeasuredZero() {
        ingestService.ingest(event(
                "event-missing-measures",
                1,
                "TURN_COMPLETED",
                "turn-missing-measures",
                Map.of("intent", "balance", "input_summary", "查询余额")));

        Session session = sessionRepository.findBySessionId("session-ordered").orElseThrow();
        SessionTurn turn = turnRepository.findBySessionIdOrderByTurnNumberAsc("session-ordered").get(0);

        assertThat(turn.getTokens()).isNull();
        assertThat(turn.getDurationMs()).isNull();
        assertThat(session.getTotalTokens()).isNull();
        assertThat(session.getDurationMs()).isNull();
    }

    @Test
    void sessionCancelledClosesTheSameTurn() {
        ingestService.ingest(event(
                "event-cancel-start",
                1,
                "TURN_STARTED",
                "turn-cancel",
                Map.of("intent", "transfer", "input_summary", "转账")));
        ingestService.ingest(event(
                "event-cancel-end",
                2,
                "SESSION_CANCELLED",
                "turn-cancel",
                Map.of()));

        Session session = sessionRepository.findBySessionId("session-ordered").orElseThrow();
        SessionTurn turn = turnRepository.findBySessionIdOrderByTurnNumberAsc("session-ordered").get(0);

        assertThat(session.getStatus()).isEqualTo("cancelled");
        assertThat(turn.getStatus()).isEqualTo("cancelled");
        assertThat(turn.getTurnId()).isEqualTo("turn-cancel");
        assertThat(turnRepository.count()).isEqualTo(1);
    }

    @Test
    void contextCommitCompactionAndNextTurnKeepCausalVersions() {
        ingestService.ingest(event("ctx-start", 1, "TURN_STARTED", "turn-1",
                Map.of("input_summary", "查询余额")));
        ingestService.ingest(event("ctx-commit", 2, "CONTEXT_COMMITTED", "turn-1",
                Map.of("context_version", "v1", "epoch", 1)));
        ingestService.ingest(event("ctx-compact", 3, "CONTEXT_COMPACTED", "turn-1",
                Map.of("context_version", "v2", "caused_by_event_id", "ctx-commit", "epoch", 2)));
        ingestService.ingest(event("ctx-next", 4, "TURN_STARTED", "turn-2",
                Map.of("input_summary", "下一轮", "context_version", "v2", "caused_by_event_id", "ctx-compact", "epoch", 2)));

        var facts = factRepository.findAll();
        assertThat(facts).hasSize(4);
        assertThat(facts).extracting(SessionFactEvent::getEventType)
                .containsExactlyInAnyOrder("TURN_STARTED", "CONTEXT_COMMITTED", "CONTEXT_COMPACTED", "TURN_STARTED");
        SessionFactEvent compact = facts.stream().filter(fact -> "ctx-compact".equals(fact.getEventId())).findFirst().orElseThrow();
        assertThat(compact.getSafeProjectionJson()).contains("\"context_version\":\"v2\"").contains("ctx-commit");
        SessionFactEvent next = facts.stream().filter(fact -> "ctx-next".equals(fact.getEventId())).findFirst().orElseThrow();
        assertThat(next.getSafeProjectionJson()).contains("ctx-compact").contains("\"context_version\":\"v2\"");
        assertThat(turnRepository.findBySessionIdOrderByTurnNumberAsc("session-ordered")).hasSize(2);
    }

    private SessionEventIngestRequest event(
            String eventId,
            long sequence,
            String eventType,
            String turnId,
            Map<String, Object> safeProjection) {
        return new SessionEventIngestRequest(
                "1.0",
                eventId,
                eventType,
                Instant.parse("2026-08-25T03:21:45Z").plusSeconds(sequence),
                "mobile-ai-bank-agent",
                "session-ordered",
                turnId,
                sequence,
                "4bf92f3577b34da6a3ce929d0e0e4736",
                "graph-run-1",
                null,
                "bank.transfer",
                "COMPLETED",
                null,
                safeProjection);
    }
}
