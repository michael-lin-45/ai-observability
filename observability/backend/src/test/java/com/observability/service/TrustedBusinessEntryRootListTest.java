package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.BankInputExecutionIdentity;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanBusinessCandidate;
import com.observability.repository.SpanCandidateBackfill;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import com.observability.session.SessionFactEvent;
import com.observability.session.SessionFactEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * D8 regression suite: trusted business entry root (workflow.input with BankInputExecutionIdentity)
 * must appear consistently in exact-ID list, default paginated list, legacy rollback, and projection,
 * while strictly rejecting ordinary HTTP 200/503, Outbox/exporter noise, forged labels, wrong producer/system,
 * missing/conflicting identifiers, child-only spans, and multi-root ambiguity.
 */
class TrustedBusinessEntryRootListTest {

    private static final Instant T0 = Instant.parse("2026-12-25T05:00:00Z");
    private static final String EXEC_ID = "b5629055-4a53-4e78-9a0e-1bfd78b54251";
    private static final String SESSION_ID = "bank-demo-ed211cb9-5b19-427f-98c2-1b3e05e9320e";
    private static final String TURN_ID = "7ceb3b7d-0fe9-4efe-90f7-40b6bbfc9bf6";
    private static final String REQ_ID = "e697013a-34c2-42d4-89ce-9ae869ca04ae";
    private static final String TRACE_ID = "68ba86ca47b78c5ab10c35b2b136e941";
    private static final String ROOT_SPAN_ID = "48faa778ee363807";

    private SpanRepository spanRepository;
    private SessionFactEventRepository sessionFactEvents;
    private SystemDirectory systemDirectory;
    private TraceQueryService service;

    @BeforeEach
    void setUp() {
        spanRepository = mock(SpanRepository.class);
        SessionRepository sessionRepository = mock(SessionRepository.class);
        SessionTurnRepository sessionTurnRepository = mock(SessionTurnRepository.class);
        RedisMetricsService redisMetrics = mock(RedisMetricsService.class);
        sessionFactEvents = mock(SessionFactEventRepository.class);
        systemDirectory = mock(SystemDirectory.class);

        RegisteredSystem bank = new RegisteredSystem(
                BankInputExecutionIdentity.SYSTEM,
                "jiuwen-v1",
                Set.of(BankInputExecutionIdentity.PRODUCER, "mobile-bank-jiuwen-java"),
                "prod",
                "ACTIVE");
        when(systemDirectory.systems()).thenReturn(List.of(bank));
        when(systemDirectory.systemKeyForProducer(BankInputExecutionIdentity.PRODUCER))
                .thenReturn(Optional.of(BankInputExecutionIdentity.SYSTEM));
        when(sessionFactEvents.findByTraceIdAndSystemKey(any(), any())).thenReturn(List.of());
        when(sessionTurnRepository.findByTraceId(any())).thenReturn(List.of());

        service = new TraceQueryService(spanRepository, sessionRepository, sessionTurnRepository,
                redisMetrics, new ObjectMapper());
        ReflectionTestUtils.setField(service, "systemDirectory", systemDirectory);
        ReflectionTestUtils.setField(service, "sessionFactEvents", sessionFactEvents);
    }

    @Test
    void positiveControlTrustedWorkflowInputErrorRootAppearsInExactAndDefaultListWithoutReceipt() {
        SpanEntity root = trustedRootSpan(TRACE_ID, ROOT_SPAN_ID, "ERROR", validAttrs());
        assertThat(SpanBusinessCandidate.matches(
                root.getSystemKey(), root.getParentSpanId(), root.getOperationName(), root.getAttributes()))
                .isTrue();

        SystemQueryScope scope = new SystemQueryScope(BankInputExecutionIdentity.SYSTEM, Set.of(BankInputExecutionIdentity.SYSTEM));
        when(spanRepository.findByTraceIdIn(List.of(TRACE_ID))).thenReturn(List.of(root));
        when(spanRepository.findTraceIdsByPrefix(any(), anyInt(), anyCollection())).thenReturn(List.of(TRACE_ID));

        Map<String, Object> exact = service.listTracesPaginated(
                null, null, null, null, null, TRACE_ID, null, 50, 0, 10, scope);
        assertThat(exact.get("totalElements")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        List<com.observability.dto.TraceListVO> exactContent =
                (List<com.observability.dto.TraceListVO>) exact.get("content");
        assertThat(exactContent).hasSize(1);
        assertThat(exactContent.get(0).getTraceId()).isEqualTo(TRACE_ID);
        assertThat(exactContent.get(0).getStatusCode()).isEqualTo("ERROR");
        assertThat(exactContent.get(0).getSystemKey()).isEqualTo(BankInputExecutionIdentity.SYSTEM);
        assertThat(exactContent.get(0).getSessionId()).isEqualTo(SESSION_ID);

        when(spanRepository.findBusinessTracePageSince(any(), anyInt(), anyInt(), anyList()))
                .thenReturn(List.<Object[]>of(new Object[]{TRACE_ID, 1L}));
        Map<String, Object> paged = service.listTracesPaginated(
                null, null, null, null, null, null, null, 50, 0, 10, scope);
        assertThat(paged.get("totalElements")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        List<com.observability.dto.TraceListVO> pagedContent =
                (List<com.observability.dto.TraceListVO>) paged.get("content");
        assertThat(pagedContent).hasSize(1);
        assertThat(pagedContent.get(0).getTraceId()).isEqualTo(TRACE_ID);
    }

    @Test
    void negativeControlsRejectOrdinaryHttpNoiseWrongSourceChildOnlyMultiRootAndConflicts() {
        SystemQueryScope scope = new SystemQueryScope(null,
                Set.of(BankInputExecutionIdentity.SYSTEM, "other-system"));

        // 1. Ordinary HTTP 200 and HTTP 503 without trusted execution group
        SpanEntity http200 = span("t-http-200", "s1", null, BankInputExecutionIdentity.SYSTEM,
                BankInputExecutionIdentity.PRODUCER, "HTTP POST /api/chat", "SERVER", "OK",
                "{\"ai.span.kind\":\"HTTP\",\"http.response.status_code\":\"200\"}");
        SpanEntity http503 = span("t-http-503", "s2", null, BankInputExecutionIdentity.SYSTEM,
                BankInputExecutionIdentity.PRODUCER, "HTTP POST /api/chat", "SERVER", "ERROR",
                "{\"ai.span.kind\":\"HTTP\",\"http.response.status_code\":\"503\"}");

        // 2. Outbox & collector self-noise
        SpanEntity outbox = span("t-outbox", "s3", null, BankInputExecutionIdentity.SYSTEM,
                "SessionOutboxDispatcher", "SessionOutboxDispatcher.dispatchOnce", "INTERNAL", "OK", "{}");
        SpanEntity exporter = span("t-exporter", "s4", null, BankInputExecutionIdentity.SYSTEM,
                "telemetry-exporter", "otlp.export", "CLIENT", "ERROR", "{}");

        // 3. Forged labels / wrong operation
        SpanEntity forgedOp = trustedRootSpan("t-forged-op", "s5", "ERROR", validAttrs());
        forgedOp.setOperationName("HTTP POST /api/jiuwen/workflow-bank/chat");

        // 4. Wrong system / cross-domain
        SpanEntity wrongSystem = trustedRootSpan("t-wrong-sys", "s6", "ERROR", validAttrs());
        wrongSystem.setSystemKey("other-system");

        // 5. Wrong producer attribute
        SpanEntity wrongProducer = trustedRootSpan("t-wrong-prod", "s7", "ERROR",
                "{\"bank.input.execution.id\":\"" + EXEC_ID + "\",\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"producer.id\":\"forged-producer\",\"session.id\":\"" + SESSION_ID + "\","
                        + "\"input.turn.id\":\"" + TURN_ID + "\"}");

        // 6. Missing / invalid execution group or missing session/turn
        SpanEntity missingMode = trustedRootSpan("t-miss-mode", "s8", "ERROR",
                "{\"bank.input.execution.id\":\"" + EXEC_ID + "\",\"bank.input.execution.version\":\"1\","
                        + "\"session.id\":\"" + SESSION_ID + "\",\"input.turn.id\":\"" + TURN_ID + "\"}");
        SpanEntity missingTurn = trustedRootSpan("t-miss-turn", "s9", "ERROR",
                "{\"bank.input.execution.id\":\"" + EXEC_ID + "\",\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"session.id\":\"" + SESSION_ID + "\"}");
        SpanEntity conflictSession = trustedRootSpan("t-conflict-sess", "s10", "ERROR",
                "{\"bank.input.execution.id\":\"" + EXEC_ID + "\",\"bank.input.execution.version\":\"1\","
                        + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                        + "\"session.id\":\"s-a\",\"session_id\":\"s-b\",\"input.turn.id\":\"" + TURN_ID + "\"}");

        // 7. Child-only span carrying the execution group
        SpanEntity childOnly = trustedRootSpan("t-child-only", "s11", "ERROR", validAttrs());
        childOnly.setParentSpanId("parent-0001");

        for (SpanEntity negative : List.of(http200, http503, outbox, exporter, forgedOp,
                wrongSystem, wrongProducer, missingMode, missingTurn, conflictSession, childOnly)) {
            assertThat(SpanBusinessCandidate.matches(
                    negative.getSystemKey(), negative.getParentSpanId(), negative.getOperationName(), negative.getAttributes()))
                    .as("projection must reject %s", negative.getTraceId()).isFalse();
            when(spanRepository.findByTraceIdIn(List.of(negative.getTraceId()))).thenReturn(List.of(negative));
            Map<String, Object> exact = service.listTracesPaginated(
                    null, null, null, null, null, negative.getTraceId(), null, 50, 0, 10, scope);
            assertThat(exact.get("totalElements"))
                    .as("exact list must reject %s", negative.getTraceId()).isEqualTo(0);
        }

        // 8. Multi-root ambiguity in same trace
        SpanEntity rootA = trustedRootSpan("t-multi-root", "r1", "ERROR", validAttrs());
        SpanEntity rootB = span("t-multi-root", "r2", null, BankInputExecutionIdentity.SYSTEM,
                BankInputExecutionIdentity.PRODUCER, "workflow.other", "INTERNAL", "OK", "{}");
        when(spanRepository.findByTraceIdIn(List.of("t-multi-root"))).thenReturn(List.of(rootA, rootB));
        Map<String, Object> multiRoot = service.listTracesPaginated(
                null, null, null, null, null, "t-multi-root", null, 50, 0, 10, scope);
        assertThat(multiRoot.get("totalElements")).isEqualTo(0);

        // 9. Conflicting persisted receipt
        SessionFactEvent conflicting = mock(SessionFactEvent.class);
        when(conflicting.getProducer()).thenReturn(BankInputExecutionIdentity.PRODUCER);
        when(conflicting.getSessionId()).thenReturn("different-session");
        when(conflicting.getTurnId()).thenReturn(TURN_ID);
        when(conflicting.getSafeProjectionJson()).thenReturn("{}");
        when(sessionFactEvents.findByTraceIdAndSystemKey(TRACE_ID, BankInputExecutionIdentity.SYSTEM))
                .thenReturn(List.of(conflicting));
        SpanEntity root = trustedRootSpan(TRACE_ID, ROOT_SPAN_ID, "ERROR", validAttrs());
        when(spanRepository.findByTraceIdIn(List.of(TRACE_ID))).thenReturn(List.of(root));
        Map<String, Object> conflicted = service.listTracesPaginated(
                null, null, null, null, null, TRACE_ID, null, 50, 0, 10, scope);
        assertThat(conflicted.get("totalElements")).isEqualTo(0);
    }

    @Test
    void isolatedSyntheticLegacyNullAndFalseRowsUpgradeAndRollbackCleanly() throws Exception {
        try (Connection db = DriverManager.getConnection("jdbc:h2:mem:d8-upgrade-" + UUID.randomUUID() + ";MODE=MySQL", "sa", "")) {
            try (var s = db.createStatement()) {
                s.execute("CREATE TABLE spans(id BIGINT PRIMARY KEY, system_key VARCHAR, trace_id VARCHAR, "
                        + "span_id VARCHAR, parent_span_id VARCHAR, operation_name VARCHAR, start_time TIMESTAMP, "
                        + "attributes CLOB, business_candidate_v1 BOOLEAN)");
            }
            insertSql(db, 1, BankInputExecutionIdentity.SYSTEM, "legacy-null-root", null, "workflow.input", validAttrs(), null);
            insertSql(db, 2, BankInputExecutionIdentity.SYSTEM, "legacy-false-root", "", "workflow.input", validAttrs(), false);
            insertSql(db, 3, BankInputExecutionIdentity.SYSTEM, "legacy-false-child", "p1", "workflow.input", validAttrs(), false);
            insertSql(db, 4, BankInputExecutionIdentity.SYSTEM, "legacy-false-noise", null, "HTTP POST /api", "{\"ai.span.kind\":\"HTTP\"}", false);
            db.setAutoCommit(false);

            // Step 1: Standard NULL backfill upgrades id=1 to TRUE
            var nullBatch = SpanCandidateBackfill.runBatch(db, 0, 4, 10);
            assertThat(nullBatch.scanned()).isEqualTo(1);
            assertThat(nullBatch.updated()).isEqualTo(1);
            db.commit();

            // Step 2: Controlled trusted-root upgrade upgrades ONLY id=2 (FALSE -> TRUE), leaving child(3) and noise(4) FALSE
            var upgradeBatch = SpanCandidateBackfill.runTrustedRootUpgradeBatch(db, 0, 4, 10);
            assertThat(upgradeBatch.scanned()).isEqualTo(1);
            assertThat(upgradeBatch.updated()).isEqualTo(1);
            db.commit();

            try (var s = db.createStatement(); var rs = s.executeQuery("SELECT id, business_candidate_v1 FROM spans ORDER BY id")) {
                assertThat(rs.next()).isTrue(); assertThat(rs.getObject(2)).isEqualTo(true);
                assertThat(rs.next()).isTrue(); assertThat(rs.getObject(2)).isEqualTo(true);
                assertThat(rs.next()).isTrue(); assertThat(rs.getObject(2)).isEqualTo(false);
                assertThat(rs.next()).isTrue(); assertThat(rs.getObject(2)).isEqualTo(false);
            }
        }
    }

    private static String validAttrs() {
        return "{\"ai.span.kind\":\"HTTP\",\"session.id\":\"" + SESSION_ID + "\","
                + "\"input.turn.id\":\"" + TURN_ID + "\",\"input.request.id\":\"" + REQ_ID + "\","
                + "\"bank.input.execution.id\":\"" + EXEC_ID + "\","
                + "\"bank.input.execution.version\":\"1\","
                + "\"bank.input.execution.source_mode\":\"BANK_INPUT_EXECUTION_V1\","
                + "\"system.key\":\"" + BankInputExecutionIdentity.SYSTEM + "\"}";
    }

    private static SpanEntity trustedRootSpan(String traceId, String spanId, String status, String attrs) {
        return span(traceId, spanId, "", BankInputExecutionIdentity.SYSTEM,
                BankInputExecutionIdentity.PRODUCER, "workflow.input", "INTERNAL", status, attrs);
    }

    private static SpanEntity span(String traceId, String spanId, String parentSpanId,
                                   String systemKey, String serviceName, String op,
                                   String kind, String status, String attrs) {
        SpanEntity e = new SpanEntity();
        e.setTraceId(traceId);
        e.setSpanId(spanId);
        e.setParentSpanId(parentSpanId);
        e.setSystemKey(systemKey);
        e.setServiceName(serviceName);
        e.setOperationName(op);
        e.setKind(kind);
        e.setStatusCode(status);
        e.setStartTime(T0);
        e.setEndTime(T0.plusMillis(120));
        e.setDurationMs(120L);
        e.setAttributes(attrs);
        return e;
    }

    private static void insertSql(Connection db, long id, String sys, String trace, String parent,
                                  String op, String attrs, Boolean flag) throws Exception {
        try (var ps = db.prepareStatement("INSERT INTO spans(id,system_key,trace_id,parent_span_id,operation_name,start_time,attributes,business_candidate_v1) VALUES(?,?,?,?,?,?,?,?)")) {
            ps.setLong(1, id); ps.setString(2, sys); ps.setString(3, trace); ps.setString(4, parent);
            ps.setString(5, op); ps.setTimestamp(6, Timestamp.from(T0)); ps.setString(7, attrs);
            ps.setObject(8, flag); ps.executeUpdate();
        }
    }
}
