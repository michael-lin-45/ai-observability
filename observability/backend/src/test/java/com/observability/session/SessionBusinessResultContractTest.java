package com.observability.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.repository.SessionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF", "composite-identity.enabled=true"
})
@Import({JacksonAutoConfiguration.class, SessionEventIngestService.class,
        SessionMaterializer.class, SessionBusinessResultContractTest.Directory.class})
class SessionBusinessResultContractTest {
    @Autowired SessionEventIngestService ingest;
    @Autowired SessionFactEventRepository facts;
    @Autowired SessionInboxEventRepository inbox;
    @Autowired SessionRepository sessions;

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
    void availableObjectPersistsAndFactReadsBackTheApprovedWireShape() {
        var result = ingest.ingest(completed("turn-available", "AVAILABLE", null,
            object("COMPLETED", operation("op-1", "call-1", 1, "COMPLETED", 12800.5))));

        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(facts.findAll()).singleElement().satisfies(fact -> {
            assertThat(fact.getSafeProjectionJson()).contains("\"schema_version\":\"1\"")
                .contains("\"business_result_state\":\"AVAILABLE\"")
                .contains("\"operation_id\":\"op-1\"")
                .contains("\"code_source\":\"TOOL_STATUS\"");
        });
        assertThat(unknownSessions()).isZero();
    }

    @Test
    void waitingSourceKeepsVerifiedPartialOperations() {
        var result = ingest.ingest(completed("turn-partial", "WAITING_SOURCE", "SIGNATURE_INVALID",
            object("MIXED", operation("op-1", "call-1", 1, "COMPLETED", 100))));

        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(facts.findAll()).singleElement().satisfies(fact -> {
            assertThat(fact.getSafeProjectionJson()).contains("\"business_result_reason\":\"SIGNATURE_INVALID\"")
                .contains("\"operations\":[{").contains("\"operation_id\":\"op-1\"");
        });
    }

    @Test
    void toolFailurePersistsWithToolCodeAndNoSuccessReceipt() {
        Map<String, Object> op = operation("op-fail", "call-fail", 1, "FAILED", 0);
        op.put("code_source", "TOOL_CODE");
        op.put("result_code", "TOOL_ERROR");
        var result = ingest.ingest(completed("turn-tool-fail", "AVAILABLE", null,
            object("FAILED", op)));
        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(facts.findAll()).singleElement().satisfies(fact ->
            assertThat(fact.getSafeProjectionJson()).contains("\"code_source\":\"TOOL_CODE\"")
                .doesNotContain("receipt_kind"));
    }

    @Test
    void remoteFailurePersistsWithRemoteErrorCode() {
        Map<String, Object> op = operation("op-remote", "call-remote", 1, "FAILED", 0);
        op.put("code_source", "REMOTE_ERROR_CODE");
        op.put("result_code", "REMOTE_TIMEOUT");
        var result = ingest.ingest(completed("turn-remote-fail", "AVAILABLE", null,
            object("FAILED", op)));
        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(facts.findAll()).singleElement().satisfies(fact ->
            assertThat(fact.getSafeProjectionJson()).contains("REMOTE_ERROR_CODE"));
    }

    @Test
    void confirmationCancellationPersistsWithConfirmationStatus() {
        Map<String, Object> op = operation("op-cancel", "call-cancel", 1, "CANCELLED", 0);
        op.put("code_source", "CONFIRMATION_STATUS");
        op.put("result_code", "CANCELLED");
        var result = ingest.ingest(completed("turn-cancel", "AVAILABLE", null,
            object("CANCELLED", op)));
        assertThat(result.outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        assertThat(facts.findAll()).singleElement().satisfies(fact ->
            assertThat(fact.getSafeProjectionJson()).contains("CONFIRMATION_STATUS"));
    }

    @Test
    void sameEventIdWithDifferentObjectIsConflictAndDoesNotRewriteTheFact() {
        var first = completed("turn-conflict", "AVAILABLE", null,
            object("COMPLETED", operation("op-1", "call-1", 1, "COMPLETED", 100)));
        assertThat(ingest.ingest(first).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
        String before = facts.findAll().get(0).getSafeProjectionJson();

        var changed = completed("turn-conflict", "AVAILABLE", null,
            object("COMPLETED", operation("op-1", "call-1", 1, "COMPLETED", 200)));
        assertThat(ingest.ingest(changed).outcome()).isEqualTo(SessionEventIngestOutcome.EVENT_CONFLICT);
        assertThat(facts.count()).isEqualTo(1);
        assertThat(facts.findAll().get(0).getSafeProjectionJson()).isEqualTo(before);
    }

    @Test
    void invalidObjectIsRejectedBeforeAnyFactOrUnknownSession() {
        var tooMany = new java.util.ArrayList<Map<String, Object>>();
        for (int i = 0; i < 17; i++) tooMany.add(operation("op-" + i, "call-" + i, 1, "COMPLETED", i));
        Map<String, Object> projection = projection("AVAILABLE", null,
            object("COMPLETED", tooMany.toArray(Map[]::new)));

        assertThat(ingest.ingest(completed("turn-invalid", projection)).outcome())
            .isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(facts.count()).isZero();
        assertThat(inbox.count()).isZero();
        assertThat(sessions.count()).isZero();
        assertThat(unknownSessions()).isZero();
    }

    @Test
    void integerAndDecimalReceiptsNormalizeToTheSameCanonicalObject() {
        var canonicalizer = new SessionEnvelopeCanonicalizer(new com.fasterxml.jackson.databind.ObjectMapper());
        var integer = canonicalizer.incoming(completed("turn-norm", "AVAILABLE", null,
            object("COMPLETED", operation("op-1", "call-1", 1, "COMPLETED", 100))));
        var decimal = canonicalizer.incoming(completed("turn-norm", "AVAILABLE", null,
            object("COMPLETED", operation("op-1", "call-1", 1, "COMPLETED", 100.0))));

        assertThat(integer.projection()).isEqualTo(decimal.projection());
    }

    @Test
    void unregisteredProducerWithNewObjectIsRejectedBeforeAnyFact() {
        var registered = completed("turn-owner", "AVAILABLE", null,
            object("COMPLETED", operation("op-1", "call-1", 1, "COMPLETED", 100)));
        var unknown = new SessionEventIngestRequest(registered.schemaVersion(), registered.eventId(),
            registered.eventType(), registered.occurredAt(), "unregistered-owner", registered.sessionId(),
            registered.turnId(), registered.sequence(), registered.traceId(), registered.graphRunId(),
            registered.resumeOfGraphRunId(), registered.graphId(), registered.status(), registered.payloadRef(),
            registered.safeProjection());

        assertThat(ingest.ingest(unknown).outcome()).isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(facts.count()).isZero();
        assertThat(inbox.count()).isZero();
        assertThat(unknownSessions()).isZero();
    }

    @Test
    void camelCaseObjectIsRejected() {
        Map<String, Object> projection = projection("AVAILABLE", null, Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(Map.of("operationId", "op-1", "codeSource", "TOOL_STATUS"))));
        assertThat(ingest.ingest(completed("turn-camel", projection)).outcome())
            .isEqualTo(SessionEventIngestOutcome.INVALID);
        assertThat(facts.count()).isZero();
    }

    private static SessionEventIngestRequest completed(String turn, String state, String reason,
            Map<String, Object> object) {
        return completed(turn, projection(state, reason, object));
    }

    private static SessionEventIngestRequest completed(String turn, Map<String, Object> projection) {
        return new SessionEventIngestRequest("1.1", String.format("%064x", 1L), "TURN_COMPLETED",
            Instant.parse("2026-10-18T03:00:00Z"), "p161-owner", "p161-session", turn, 1,
            null, null, null, null, "COMPLETED", null, projection);
    }

    private static Map<String, Object> projection(String state, String reason, Map<String, Object> object) {
        Map<String, Object> projection = new LinkedHashMap<>();
        projection.put("business_result_state", state);
        if (reason != null) projection.put("business_result_reason", reason);
        projection.put("business_result", object);
        return projection;
    }

    private static Map<String, Object> object(String summary, Map<String, Object>... operations) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("schema_version", "1");
        object.put("scope", "DEMO");
        object.put("summary", summary);
        object.put("operations", List.of(operations));
        return object;
    }

    private static Map<String, Object> operation(String operationId, String toolCallId, int attempt,
            String outcome, double balance) {
        Map<String, Object> operation = new LinkedHashMap<>();
        operation.put("operation_id", operationId);
        operation.put("tool_call_id", toolCallId);
        operation.put("attempt", attempt);
        operation.put("tool_name", "query_balance");
        operation.put("outcome", outcome);
        operation.put("result_code", "COMPLETED");
        operation.put("code_source", "TOOL_STATUS");
        if ("COMPLETED".equals(outcome)) {
            operation.put("receipt_kind", "DEMO_QUERY_RESULT");
            operation.put("receipt", Map.of("balance", balance, "currency", "CNY"));
        }
        return operation;
    }

    private long unknownSessions() {
        return sessions.findAll().stream().filter(s -> "UNKNOWN".equals(s.getSystemKey())).count();
    }
}
