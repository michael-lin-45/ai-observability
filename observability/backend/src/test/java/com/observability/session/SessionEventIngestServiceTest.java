package com.observability.session;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.SatisfactionFunnelQueryAdapter;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.IngestServicePrincipal;
import com.observability.security.SystemQueryScope;
import com.observability.service.SessionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=session-ingest-service-slice",
        "observability.session.spring-product-receipt.enabled=true",
        "observability.session.spring-transfer-receipt.enabled=true"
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

    @Autowired
    private SpanRepository spans;

    private static final String ATTEMPT_A = "ea79e158-2952-405e-b19f-013812345678";
    private static final String ATTEMPT_B = "4e6f189b-3031-46f2-8c45-65f4b855510c";
    private static final String SHARED_TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

    @BeforeEach
    void authenticateSpringIngest() {
        authenticateIngest(Set.of("mbank-demo"));
    }

    @AfterEach
    void clearIngestAuthentication() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateIngest(Set<String> systems) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new IngestServicePrincipal("telemetry-ingest", systems), null, List.of()));
        SecurityContextHolder.setContext(context);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SESSION_COMPLETED", "SESSION_CANCELLED"})
    void lateRatingUpdatesCoverageInTheOriginalSessionWindow(String terminalEvent) {
        String sessionId = "late-rating";
        String producer = "mobile-ai-bank-agent";
        String system = "mbank-demo";
        Instant from = Instant.parse("2026-12-02T12:00:00Z");
        Instant started = from.plusSeconds(30);
        Instant ended = from.plusSeconds(100);
        Instant to = from.plusSeconds(300);
        Instant rated = from.plusSeconds(660);
        var identity = new SessionIdentity(system, producer, sessionId);
        var catalog = new BackendMetricCatalog();
        var adapter = new SatisfactionFunnelQueryAdapter(sessionRepository, catalog, Duration.ofHours(1));
        var originalWindow = catalog.governQuery("BUS-021", null, from, to, "5m", Map.of())
                .withSystemKey(system).withGrantedSystemKeys(List.of(system));
        var ratingWindow = catalog.governQuery("BUS-021", null, to, rated.plusSeconds(60), "5m", Map.of())
                .withSystemKey(system).withGrantedSystemKeys(List.of(system));

        factRepository.saveAllAndFlush(List.of(
                storedSessionFact(producer, sessionId, 1, "SESSION_STARTED", started, "{}"),
                storedSessionFact(producer, sessionId, 2, terminalEvent, ended, "{}")));
        materializer.rebuild(identity);
        assertThat(adapter.query(originalWindow).points()).extracting(MetricPoint::count, MetricPoint::sum)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1.0, 0.0));

        factRepository.saveAndFlush(storedSessionFact(producer, sessionId, 3, "USER_FEEDBACK_RECORDED", rated,
                "{\"feedback_rating\":\"satisfied\"}"));
        materializer.rebuild(identity);

        var session = sessionRepository.findBySystemKeyAndProducerAndSessionId(system, producer, sessionId)
                .orElseThrow();
        assertThat(session.getEndTime()).isEqualTo(ended);
        assertThat(session.getDurationSeconds()).isEqualTo(70L);
        assertThat(session.getSatisfactionRating()).isEqualTo("satisfied");
        assertThat(adapter.query(originalWindow).points()).extracting(MetricPoint::count, MetricPoint::sum)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1.0, 1.0));
        assertThat(adapter.query(ratingWindow).status()).isEqualTo(MetricDataStatus.NO_DATA);
    }

    private static SessionFactEvent storedSessionFact(String producer, String sessionId, long sequence,
            String eventType, Instant occurredAt, String projection) {
        var request = new SessionEventIngestRequest("1.0", sessionId + "-" + sequence, eventType, occurredAt,
                producer, sessionId, null, sequence, null, null, null, null, null, null, Map.of());
        var fact = new SessionFactEvent(request, projection, occurredAt);
        fact.assignSystemKey("mbank-demo");
        return fact;
    }

    @Test
    void springAttemptRequiresRegisteredMachineScopeBeforeAnyFactOrDuplicateRead() {
        var request = requestAttempt("mobile-ai-bank-agent", "attempt-acl", "turn", 1, "TURN_COMPLETED", SHARED_TRACE,
                Map.of("attempt_id", ATTEMPT_A, "output_summary", "a".repeat(8192)));
        authenticateIngest(Set.of("jiuwenclaw"));
        assertThatThrownBy(() -> ingestService.ingest(request)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("INGEST_SYSTEM_DENIED");
        assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "mbank-demo", "mobile-ai-bank-agent", "attempt-acl")).isEmpty();
        authenticateSpringIngest();
        assertThat(ingestService.ingest(request).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        authenticateIngest(Set.of("jiuwenclaw"));
        assertThatThrownBy(() -> ingestService.ingest(request)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("INGEST_SYSTEM_DENIED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.0", "1.1"})
    void springMachineCannotWriteJiuwenclawFacts(String schemaVersion) {
        var request = new SessionEventIngestRequest(
                schemaVersion, String.format("%064x", 0xA4L), "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:30:00Z"), "jiuwenclaw", "cross-system-session",
                "cross-system-turn", 1, SHARED_TRACE, null, null, null, "COMPLETED", null,
                Map.of("output_summary", "safe"));

        assertThatThrownBy(() -> ingestService.ingest(request))
                .isInstanceOfSatisfying(ResponseStatusException.class, denial -> {
                    assertThat(denial.getStatusCode().value()).isEqualTo(403);
                    assertThat(denial.getReason()).isEqualTo("INGEST_SYSTEM_DENIED");
                });
        assertThat(inboxRepository.count()).isZero();
        assertThat(factRepository.count()).isZero();
        assertThat(sessionRepository.count()).isZero();
        assertThat(turnRepository.count()).isZero();
    }

    @Test
    void batchKeepsPerItemResultsAndHealthySiblingsWhenSpringAttemptIsDenied() {
        var allowed = requestAttempt("jiuwenclaw", "batch-allowed", "turn-a", 1, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("output_summary", "safe"));
        var later = requestAttempt("jiuwenclaw", "batch-allowed", "turn-b", 2, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("output_summary", "safe"));
        var denied = requestAttempt("mobile-ai-bank-agent", "batch-denied", "turn", 1, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_A));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        var controller = new SessionEventIngestController(ingestService, mapper);
        authenticateIngest(Set.of("jiuwenclaw"));
        var first = controller.ingestBatch(mapper.valueToTree(List.of(allowed, denied, later)));
        assertThat(first.getStatusCode().value()).isEqualTo(207);
        var results = mapper.valueToTree(first.getBody()).path("data").path("results");
        assertThat(results.get(0).path("http_status").asInt()).isEqualTo(202);
        assertThat(results.get(1).path("http_status").asInt()).isEqualTo(403);
        assertThat(results.get(1).path("result").path("data").path("reason_code").asText()).isEqualTo("INGEST_SYSTEM_DENIED");
        assertThat(results.get(2).path("http_status").asInt()).isEqualTo(202);
        var retry = controller.ingestBatch(mapper.valueToTree(List.of(allowed, denied, later)));
        var replay = mapper.valueToTree(retry.getBody()).path("data").path("results");
        assertThat(replay.get(0).path("http_status").asInt()).isEqualTo(200);
        assertThat(replay.get(1).path("http_status").asInt()).isEqualTo(403);
        assertThat(replay.get(2).path("http_status").asInt()).isEqualTo(200);
        assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "mbank-demo", "mobile-ai-bank-agent", "batch-denied")).isEmpty();
    }

    @Test
    void lengthExceptionAppliesOnlyToBothSummaryFieldsForAuthorizedSpringTerminalAttempts() {
        String spring = "mobile-ai-bank-agent";
        assertThat(ingestService.ingest(requestAttempt(spring, "ordinary-limit", "turn", 1, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("output_summary", "a".repeat(512)))).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(requestAttempt(spring, "ordinary-limit", "turn", 2, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("output_summary", "a".repeat(513)))).reasonCode()).isEqualTo("SAFE_PROJECTION_VALUE_TOO_LONG");
        assertThat(ingestService.ingest(requestAttempt(spring, "attempt-limit", "turn", 1, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_A, "input_summary", "a".repeat(8192)))).outcome())
                .isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(requestAttempt(spring, "attempt-limit", "turn", 2, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_B, "input_summary", "a".repeat(8193)))).reasonCode())
                .isEqualTo("SAFE_PROJECTION_VALUE_TOO_LONG");
        assertThat(ingestService.ingest(requestAttempt(spring, "attempt-limit", "turn", 2, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_B, "intent", "a".repeat(513)))).reasonCode())
                .isEqualTo("SAFE_PROJECTION_VALUE_TOO_LONG");
        var wrongSchema = new SessionEventIngestRequest("1.1", "a".repeat(64), "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:30:00Z"), spring, "wrong-schema", "turn", 1, SHARED_TRACE,
                null, null, null, "COMPLETED", null, Map.of("attempt_id", ATTEMPT_A));
        assertThat(ingestService.ingest(wrongSchema).reasonCode()).isEqualTo("SAFE_PROJECTION_FIELD_NOT_ALLOWED");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deduplicatesSpringAttemptsAndKeepsSameSessionAndTraceIdsIsolated() {
        String sessionId = "attempt-collision";
        var spring = "mobile-ai-bank-agent";
        var owner = "jiuwenclaw";
        var first = requestAttempt(spring, sessionId, "turn", 1, "TURN_FAILED", SHARED_TRACE,
                Map.of("attempt_id", ATTEMPT_A, "attempt_tokens_measured", true, "tokens", 0,
                        "output_summary", "early failure"));
        assertThat(ingestService.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);
        assertThat(ingestService.ingest(requestAttempt(spring, sessionId, "turn", 2, "TURN_COMPLETED", SHARED_TRACE,
                Map.of("attempt_id", ATTEMPT_B, "tokens", 10, "output_summary", "new answer"))).outcome())
                .isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(requestAttempt(spring, sessionId, "turn", 3, "TURN_FAILED", SHARED_TRACE,
                Map.of("attempt_id", ATTEMPT_B, "tokens", 900, "output_summary", "late duplicate"))).outcome())
                .isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        authenticateIngest(Set.of("jiuwenclaw"));
        assertThat(ingestService.ingest(requestAttempt(owner, sessionId, "turn", 1, "TURN_COMPLETED", SHARED_TRACE,
                Map.of("output_summary", "other bank", "tokens", 70))).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        authenticateSpringIngest();
        span("foreign", owner, "foreign-model", 999);
        span("own", "mbank-demo", "own-model", 3);

        var service = new SessionService(sessionRepository, turnRepository, spans, factRepository);
        var own = service.resolveSessionForRead(sessionId, null, null, new SystemQueryScope(null, Set.of("mbank-demo")));
        var other = service.resolveSessionForRead(sessionId, null, null, new SystemQueryScope(null, Set.of(owner)));
        assertThat(own.detail()).containsEntry("turnCount", 1).containsEntry("tokens", 10L);
        assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "mbank-demo", spring, sessionId)).hasSize(3);
        var ownTurn = ((List<Map<String, Object>>) own.detail().get("turns")).get(0);
        var otherTurn = ((List<Map<String, Object>>) other.detail().get("turns")).get(0);
        assertThat(ownTurn).containsEntry("aiMessage", "new answer").containsEntry("model", "own-model")
                .containsEntry("tokens", 10).containsEntry("recordedAttemptTokens", 10L);
        assertThat(ownTurn.get("attempts")).isEqualTo(List.of(
                new SessionRequestAttempt(ATTEMPT_A, SHARED_TRACE, "failed", 0),
                new SessionRequestAttempt(ATTEMPT_B, SHARED_TRACE, "completed", 10)));
        assertThat(otherTurn).containsEntry("aiMessage", "other bank").containsEntry("model", "foreign-model")
                .containsEntry("tokens", 70).doesNotContainKey("attempts");

        assertThat(ingestService.ingest(requestAttempt(spring, "attempt-fallback", "turn", 1, "TURN_FAILED", SHARED_TRACE,
                Map.of("attempt_id", ATTEMPT_A, "tokens", 0))).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        var legacyFallback = service.resolveSessionForRead("attempt-fallback", null, null,
                new SystemQueryScope(null, Set.of("mbank-demo"))).detail();
        assertThat(legacyFallback).containsEntry("tokens", 3L).containsEntry("tokenSource", "TRACE_TELEMETRY");
        var waiting = new SessionEventIngestRequest("1.0", "attempt-fallback-2", "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:21:47Z"), spring, "attempt-fallback", "turn", 2, null,
                null, null, null, "WAITING", null, Map.of("attempt_id", ATTEMPT_B));
        assertThat(ingestService.ingest(waiting).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        var missing = service.resolveSessionForRead("attempt-fallback", null, null,
                new SystemQueryScope(null, Set.of("mbank-demo"))).detail();
        var missingTurn = ((List<Map<String, Object>>) missing.get("turns")).get(0);
        assertThat(missingTurn).containsEntry("traceId", "").containsEntry("recordedAttemptTokens", null);
        assertThat(missingTurn.get("attempts")).isEqualTo(List.of(
                new SessionRequestAttempt(ATTEMPT_A, SHARED_TRACE, "failed", null),
                new SessionRequestAttempt(ATTEMPT_B, null, "waiting", null)));
        assertThat(missing).containsEntry("tokens", null);
    }

    @Test
    void admitsLongSpringSummariesOnlyForValidatedTerminalAttempts() {
        var longSummary = "13812345678 " + "a".repeat(8180);
        assertThat(ingestService.ingest(requestAttempt("mobile-ai-bank-agent", "limits", "turn", 1, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_A, "output_summary", longSummary))).outcome())
                .isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(turnRepository.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                "mbank-demo", "mobile-ai-bank-agent", "limits").get(0).getAiResponse())
                .contains("138****5678").doesNotContain("13812345678");
        assertThat(ingestService.ingest(requestAttempt("mobile-ai-bank-agent", "limits", "turn", 2, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_B, "output_summary", longSummary + "a"))).reasonCode())
                .isEqualTo("SAFE_PROJECTION_VALUE_TOO_LONG");
        assertThat(ingestService.ingest(requestAttempt("mobile-ai-bank-agent", "limits", "turn", 3, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", "not-an-id"))).reasonCode()).isEqualTo("ATTEMPT_ID_INVALID");
        assertThat(ingestService.ingest(requestAttempt("jiuwenclaw", "limits", "turn", 1, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_A))).reasonCode()).isEqualTo("SAFE_PROJECTION_FIELD_NOT_ALLOWED");
        assertThat(ingestService.ingest(requestAttempt("mobile-ai-bank-agent", "limits", "turn", 4, "TURN_STARTED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_A))).reasonCode()).isEqualTo("SAFE_PROJECTION_FIELD_NOT_ALLOWED");
        assertThat(ingestService.ingest(requestAttempt("jiuwenclaw", "limits", "turn", 2, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("output_summary", longSummary))).reasonCode()).isEqualTo("SAFE_PROJECTION_VALUE_TOO_LONG");
        assertThat(ingestService.ingest(requestAttempt("mobile-ai-bank-agent", "limits", "turn", 5, "TURN_COMPLETED",
                SHARED_TRACE, Map.of("attempt_id", ATTEMPT_B, "attempt_tokens_measured", true))).reasonCode())
                .isEqualTo("ATTEMPT_TOKEN_EVIDENCE_INVALID");
    }

    @Test
    @SuppressWarnings("unchecked")
    void governedSpringReceiptSurvivesEarlierAttemptAndProjectionRebuild() {
        var sessionId = "governed-product-after-retry";
        var failed = requestAttempt("mobile-ai-bank-agent", sessionId, "turn", 1, "TURN_FAILED", SHARED_TRACE,
                Map.of("attempt_id", ATTEMPT_A, "attempt_tokens_measured", true, "tokens", 0));
        var finalReceipt = productReceipt(sessionId, 2, ATTEMPT_B, "DOC-519066");
        assertThat(ingestService.ingest(failed).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(finalReceipt).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(finalReceipt).outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);

        var service = new SessionService(sessionRepository, turnRepository, spans, factRepository);
        var scope = new SystemQueryScope(null, Set.of("mbank-demo"));
        var warm = service.resolveSessionForRead(sessionId, null, null, scope).detail();
        var turn = ((List<Map<String, Object>>) warm.get("turns")).get(0);
        assertThat(turn).containsEntry("businessResultState", "AVAILABLE")
                .containsEntry("traceId", SHARED_TRACE).containsEntry("recordedAttemptTokens", 12L);
        assertThat(turn.get("attempts")).isEqualTo(List.of(
                new SessionRequestAttempt(ATTEMPT_A, SHARED_TRACE, "failed", 0),
                new SessionRequestAttempt(ATTEMPT_B, SHARED_TRACE, "completed", 12)));
        var business = (Map<String, Object>) turn.get("businessResult");
        var operations = (List<Map<String, Object>>) business.get("operations");
        assertThat(operations).singleElement().satisfies(op ->
                assertThat((Map<String, Object>) op.get("receipt"))
                        .containsEntry("product_code", "519066").containsEntry("document_id", "DOC-519066"));

        materializer.rebuild(SessionIdentity.of("mbank-demo", "mobile-ai-bank-agent", sessionId));
        var rebuilt = service.resolveSessionForRead(sessionId, null, null, scope).detail();
        assertThat(rebuilt.get("turns")).isEqualTo(warm.get("turns"));
        assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "mbank-demo", "mobile-ai-bank-agent", sessionId)).hasSize(2);
        assertThat(inboxRepository.existsByProducerAndEventId(finalReceipt.producer(), finalReceipt.eventId())).isTrue();
    }

    @Test
    void governedSpringReceiptKeepsOnlyOneFinalProductFactAndUnchangedReplay() {
        var sessionId = "governed-product-immutable";
        var first = productReceipt(sessionId, 1, ATTEMPT_B, "DOC-519066");
        assertThat(ingestService.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(productReceipt(sessionId, 1, ATTEMPT_B, "DOC-OTHER")).reasonCode())
                .isEqualTo("EVENT_CONTENT_CONFLICT");
        assertThat(ingestService.ingest(productReceipt(sessionId, 2, ATTEMPT_A, "DOC-519066")).reasonCode())
                .isEqualTo("INPUT_SETTLEMENT_CONFLICT");
        var sameAttempt = requestAttempt(first.producer(), sessionId, "turn", 3, "TURN_COMPLETED", SHARED_TRACE,
                Map.of("attempt_id", ATTEMPT_B, "tokens", 12));
        assertThat(ingestService.ingest(sameAttempt).reasonCode()).isEqualTo("INPUT_SETTLEMENT_CONFLICT");
        var otherAttempt = requestAttempt(first.producer(), sessionId, "turn", 3, "TURN_FAILED", SHARED_TRACE,
                Map.of("attempt_id", ATTEMPT_A, "tokens", 12));
        assertThat(ingestService.ingest(otherAttempt).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "mbank-demo", first.producer(), sessionId)).extracting(SessionFactEvent::getSchemaVersion)
                .containsExactly("1.2", "1.0");
    }

    @Test
    void governedSpringReceiptRequiresTheAttemptAndBusinessResult() {
        var sample = productReceipt("governed-product-required-fields", 1, ATTEMPT_B, "DOC-519066");
        var missingAttempt = new java.util.LinkedHashMap<>(sample.safeProjection());
        missingAttempt.remove("attempt_id");
        assertThat(ingestService.ingest(withProjection(sample, missingAttempt)).reasonCode())
                .isEqualTo("ATTEMPT_ID_INVALID");
        assertThat(ingestService.ingest(withProjection(sample, Map.of("attempt_id", ATTEMPT_B))).reasonCode())
                .isEqualTo("SPRING_PRODUCT_RECEIPT_REQUIRED");
        assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "mbank-demo", sample.producer(), sample.sessionId())).isEmpty();
    }

    @Test
    void governedSpringReceiptDisabledModeQuarantinesWithoutWritingFacts() {
        org.springframework.test.util.ReflectionTestUtils.setField(ingestService, "springProductReceiptEnabled", false);
        try {
            var receipt = productReceipt("governed-product-disabled", 1, ATTEMPT_B, "DOC-519066");
            assertThat(ingestService.ingest(receipt).outcome()).isEqualTo(SessionEventIngestOutcome.UNSUPPORTED_SCHEMA);
            assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                    "mbank-demo", receipt.producer(), receipt.sessionId())).isEmpty();
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(ingestService, "springProductReceiptEnabled", true);
        }
    }

    private static SessionEventIngestRequest withProjection(SessionEventIngestRequest request, Map<String, Object> projection) {
        return new SessionEventIngestRequest(request.schemaVersion(), request.eventId(), request.eventType(),
                request.occurredAt(), request.producer(), request.sessionId(), request.turnId(), request.sequence(),
                request.traceId(), request.graphRunId(), request.resumeOfGraphRunId(), request.graphId(),
                request.status(), request.payloadRef(), projection);
    }

    private static SessionEventIngestRequest productReceipt(String sessionId, long sequence, String attempt, String document) {
        Map<String, Object> operation = Map.of("operation_id", "product-explanation-operation",
                "tool_call_id", "product-explanation-call", "attempt", 1, "tool_name", "shared_product_knowledge",
                "outcome", "COMPLETED", "result_code", "COMPLETED", "code_source", "TOOL_STATUS",
                "receipt_kind", "DEMO_PRODUCT_EXPLANATION_RESULT_V1", "receipt", Map.of(
                        "product_code", "519066", "document_id", document, "source_version", "2026.11"));
        var projection = Map.<String, Object>of("attempt_id", attempt, "tokens", 12, "business_result_state", "AVAILABLE",
                "business_result", Map.of("schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
                        "operations", List.of(operation)));
        String eventId = String.format("%064x", (long) sessionId.hashCode() << 32 | sequence);
        return new SessionEventIngestRequest("1.2", eventId, "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:21:45Z").plusSeconds(sequence), "mobile-ai-bank-agent", sessionId,
                "turn", sequence, SHARED_TRACE, null, null, null, "COMPLETED", null, projection);
    }

    @Test
    @SuppressWarnings("unchecked")
    void governedSpringTransferRequiresMachineScopeAndSurvivesDeduplicatedSameTraceRead() {
        var amount = new BigDecimal("45.750000000012345678901");
        var receipt = transferEvent("governed-transfer", 2, Map.of(),
                Map.of("amount", amount, "currency", "CNY", "transferId", "TXN519066"));
        authenticateIngest(Set.of("mobile-bank-jiuwen-java"));
        assertThatThrownBy(() -> ingestService.ingest(receipt)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("INGEST_SYSTEM_DENIED");
        assertThat(inboxRepository.existsByProducerAndEventId(receipt.producer(), receipt.eventId())).isFalse();

        authenticateSpringIngest();
        var earlier = requestAttempt(receipt.producer(), receipt.sessionId(), receipt.turnId(), 1,
                "TURN_FAILED", "a".repeat(32), Map.of("attempt_id", ATTEMPT_B));
        assertThat(ingestService.ingest(earlier).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(receipt).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(receipt).outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);
        var changed = transferEvent(receipt.sessionId(), receipt.sequence(), Map.of(),
                Map.of("amount", 45.76, "currency", "CNY", "transferId", "TXN519066"));
        assertThat(ingestService.ingest(changed).reasonCode()).isEqualTo("EVENT_CONTENT_CONFLICT");
        var next = transferEvent(receipt.sessionId(), 3, Map.of(),
                Map.of("amount", 45.75, "currency", "CNY", "transferId", "TXN519066"));
        assertThat(ingestService.ingest(next).reasonCode()).isEqualTo("INPUT_SETTLEMENT_CONFLICT");
        assertThat(ingestService.ingest(productReceipt(receipt.sessionId(), 3, ATTEMPT_B, "DOC-519066")).reasonCode())
                .isEqualTo("INPUT_SETTLEMENT_CONFLICT");

        var sameTurnAndTraceOtherSystem = requestAttempt("jiuwenclaw", receipt.sessionId(), receipt.turnId(),
                1, "TURN_COMPLETED", SHARED_TRACE, Map.of());
        authenticateIngest(Set.of("jiuwenclaw"));
        assertThat(ingestService.ingest(sameTurnAndTraceOtherSystem).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThatThrownBy(() -> ingestService.ingest(receipt)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("INGEST_SYSTEM_DENIED");
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> ingestService.ingest(receipt)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("INGEST_SYSTEM_DENIED");

        var service = new SessionService(sessionRepository, turnRepository, spans, factRepository);
        var ownScope = new SystemQueryScope(null, Set.of("mbank-demo"));
        var otherScope = new SystemQueryScope(null, Set.of("jiuwenclaw"));
        var warm = service.resolveSessionForRead(receipt.sessionId(), null, null, ownScope).detail();
        var other = service.resolveSessionForRead(receipt.sessionId(), null, null, otherScope).detail();
        var turn = ((List<Map<String, Object>>) warm.get("turns")).get(0);
        var otherTurn = ((List<Map<String, Object>>) other.get("turns")).get(0);
        assertThat(turn).containsEntry("businessResultState", "AVAILABLE")
                .containsEntry("traceId", SHARED_TRACE);
        assertThat(turn.get("attempts")).isEqualTo(List.of(
                new SessionRequestAttempt(ATTEMPT_B, "a".repeat(32), "failed", null),
                new SessionRequestAttempt(ATTEMPT_A, SHARED_TRACE, "completed", 12)));
        assertThat(otherTurn).containsEntry("businessResult", null);
        var business = (Map<String, Object>) turn.get("businessResult");
        var operations = (List<Map<String, Object>>) business.get("operations");
        assertThat(operations).singleElement().satisfies(op -> assertThat(op)
                .containsEntry("operationId", "spring-transfer-op:" + ATTEMPT_A)
                .containsEntry("toolCallId", "spring-transfer-call:" + ATTEMPT_A)
                .containsEntry("toolName", "execute_transfer")
                .containsEntry("resultCode", "COMPLETED")
                .containsEntry("receipt", Map.of("amount", amount, "currency", "CNY", "transferId", "TXN519066")));

        materializer.rebuild(SessionIdentity.of("mbank-demo", receipt.producer(), receipt.sessionId()));
        var rebuilt = service.resolveSessionForRead(receipt.sessionId(), null, null, ownScope).detail();
        assertThat(rebuilt.get("turns")).isEqualTo(warm.get("turns"));
        assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "mbank-demo", receipt.producer(), receipt.sessionId())).extracting(SessionFactEvent::getSchemaVersion)
                .containsExactly("1.0", "1.3");

        authenticateSpringIngest();
        var laterAttemptDifferentTrace = requestAttempt(receipt.producer(), receipt.sessionId(), receipt.turnId(),
                4, "TURN_COMPLETED", "b".repeat(32),
                Map.of("attempt_id", "fbc5e8b1-3031-46f2-8c45-65f4b85551ac"));
        assertThat(ingestService.ingest(laterAttemptDifferentTrace).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        var after = service.resolveSessionForRead(receipt.sessionId(), null, null, ownScope).detail();
        var afterTurn = ((List<Map<String, Object>>) after.get("turns")).get(0);
        assertThat(afterTurn).containsEntry("traceId", "b".repeat(32)).containsEntry("businessResult", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"purchaseId", "recipient", "otherCurrency", "zeroAmount", "negativeAmount",
            "stringAmount", "infiniteAmount", "badTransferId", "sensitiveTransferId", "tool", "toolCallId",
            "result", "confirmed", "missingTimestamp", "missingAttempt", "source", "type", "projectionField",
            "payloadRef", "legacy", "product"})
    void governedSpringTransferRejectsMalformedCrossProductAndLegacyEnvelopes(String change) {
        var fields = new LinkedHashMap<String, Object>(Map.of("amount", 1, "currency", "CNY", "transferId", "TXN-01"));
        var operation = new LinkedHashMap<String, Object>();
        switch (change) {
            case "purchaseId" -> fields.put("purchaseId", "PURCHASE-01");
            case "recipient" -> fields.put("recipient", "forbidden");
            case "otherCurrency" -> fields.put("currency", "USD");
            case "zeroAmount" -> fields.put("amount", 0);
            case "negativeAmount" -> fields.put("amount", -1);
            case "stringAmount" -> fields.put("amount", "1.00");
            case "infiniteAmount" -> fields.put("amount", Double.POSITIVE_INFINITY);
            case "badTransferId" -> fields.put("transferId", "TXN\n01");
            case "sensitiveTransferId" -> fields.put("transferId", "13812345678");
            case "tool" -> operation.put("tool_name", "execute_purchase");
            case "toolCallId" -> operation.put("tool_call_id", "spring-transfer-call:" + ATTEMPT_B);
            case "result" -> operation.put("result_code", "SUCCESS");
            case "confirmed" -> operation.put("confirmation_decision", "CONFIRMED");
            case "missingTimestamp" -> operation.put("result_returned_at_utc", null);
        }
        var candidate = transferEvent("transfer-invalid-" + change, 1, operation, fields);
        var projection = new LinkedHashMap<>(candidate.safeProjection());
        if ("missingAttempt".equals(change)) projection.remove("attempt_id");
        if ("projectionField".equals(change)) projection.put("output_summary", "forbidden");
        String source = "source".equals(change) ? "jiuwenclaw" : candidate.producer();
        String event = "type".equals(change) ? "TURN_FAILED" : candidate.eventType();
        String version = switch (change) {
            case "legacy" -> "1.0";
            case "product" -> "1.2";
            default -> candidate.schemaVersion();
        };
        var invalid = new SessionEventIngestRequest(version, candidate.eventId(), event,
                candidate.occurredAt(), source, candidate.sessionId(), candidate.turnId(), candidate.sequence(),
                candidate.traceId(), null, null, null, candidate.status(),
                "payloadRef".equals(change) ? "forbidden" : null, projection);
        assertThat(ingestService.ingest(invalid).outcome()).isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(inboxRepository.existsByProducerAndEventId(invalid.producer(), invalid.eventId())).isFalse();
    }

    @Test
    void governedSpringTransferDisabledQuarantinesNewSchemaAndLeavesProductEnabled() {
        ReflectionTestUtils.setField(ingestService, "springTransferReceiptEnabled", false);
        try {
            var transferReceipt = transferEvent("transfer-disabled", 1, Map.of(),
                    Map.of("amount", 1, "currency", "CNY", "transferId", "TXN-01"));
            assertThat(ingestService.ingest(transferReceipt).outcome()).isEqualTo(SessionEventIngestOutcome.UNSUPPORTED_SCHEMA);
            assertThat(inboxRepository.existsByProducerAndEventId(transferReceipt.producer(), transferReceipt.eventId())).isFalse();
            assertThat(ingestService.ingest(productReceipt("product-still-enabled", 1, ATTEMPT_B, "DOC-519066")).outcome())
                    .isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        } finally {
            ReflectionTestUtils.setField(ingestService, "springTransferReceiptEnabled", true);
        }
    }

    private static SessionEventIngestRequest transferEvent(String sessionId, long sequence,
            Map<String, Object> operationValues, Map<String, Object> transferReceipt) {
        var operation = new LinkedHashMap<String, Object>(Map.of("operation_id", "spring-transfer-op:" + ATTEMPT_A,
                "tool_call_id", "spring-transfer-call:" + ATTEMPT_A, "attempt", 1, "tool_name", "execute_transfer",
                "outcome", "COMPLETED", "result_code", "COMPLETED", "code_source", "TOOL_STATUS",
                "result_returned_at_utc", "2026-08-25T03:21:45Z",
                "receipt_kind", "DEMO_SIMULATION_RESULT", "receipt", transferReceipt));
        operationValues.forEach((key, value) -> {
            if (value == null) operation.remove(key);
            else operation.put(key, value);
        });
        var projection = Map.<String, Object>of("attempt_id", ATTEMPT_A, "tokens", 12, "business_result_state", "AVAILABLE",
                "business_result", Map.of("schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
                        "operations", List.of(operation)));
        String eventId = String.format("%064x", (long) sessionId.hashCode() << 32 | sequence);
        return new SessionEventIngestRequest("1.3", eventId, "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:21:45Z").plusSeconds(sequence), "mobile-ai-bank-agent", sessionId,
                "turn", sequence, SHARED_TRACE, null, null, "bank.transfer", "COMPLETED", null, projection);
    }

    private SessionEventIngestRequest requestAttempt(String producer, String sessionId, String turnId, long sequence,
            String type, String traceId, Map<String, Object> projection) {
        return new SessionEventIngestRequest("1.0", sessionId + "-" + sequence, type,
                Instant.parse("2026-08-25T03:21:45Z").plusSeconds(sequence), producer, sessionId, turnId,
                sequence, traceId, null, null, null, "TURN_FAILED".equals(type) ? "FAILED" : "COMPLETED", null, projection);
    }

    private void span(String id, String system, String model, int tokens) {
        var span = new SpanEntity();
        span.setTraceId(SHARED_TRACE);
        span.setSpanId(id);
        span.setSystemKey(system);
        span.setStartTime(Instant.parse("2026-08-25T03:21:45Z"));
        span.setAttributes("{\"gen_ai.request.model\":\"" + model + "\",\"ai.token.output\":" + tokens + "}");
        spans.saveAndFlush(span);
    }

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
        authenticateIngest(Set.of("jiuwenclaw"));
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
    void springLegacyWaitingSettlesTheAttemptAndLeavesTheConversationWaitingForInput() {
        var waiting = new SessionEventIngestRequest(
                "1.0", "legacy-waiting", "TURN_COMPLETED", Instant.parse("2026-08-25T03:21:46Z"),
                "mobile-ai-bank-agent", "session-ordered", "turn-asked", 1,
                SHARED_TRACE, null, null, null, "WAITING", null, Map.of());

        assertThat(ingestService.ingest(waiting).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(ingestService.ingest(waiting).outcome()).isEqualTo(SessionEventIngestOutcome.DUPLICATE);
        assertThat(sessionRepository.findBySessionId("session-ordered").orElseThrow().getStatus())
                .isEqualTo("waiting_user");
        assertThat(turnRepository.findBySessionIdOrderByTurnNumberAsc("session-ordered"))
                .extracting(SessionTurn::getStatus).containsExactly("waiting");
        assertThat(factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "mbank-demo", "mobile-ai-bank-agent", "session-ordered"))
                .singleElement().satisfies(fact -> {
                    assertThat(fact.getEventType()).isEqualTo("TURN_COMPLETED");
                    assertThat(fact.getStatus()).isEqualToIgnoringCase("WAITING");
                });

        ingestService.ingest(event("legacy-reply", 2, "TURN_COMPLETED", "turn-replied", Map.of()));
        assertThat(sessionRepository.findBySessionId("session-ordered").orElseThrow().getStatus())
                .isEqualTo("completed");
        assertThat(turnRepository.findBySessionIdOrderByTurnNumberAsc("session-ordered"))
                .extracting(SessionTurn::getStatus).containsExactly("waiting", "completed");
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
