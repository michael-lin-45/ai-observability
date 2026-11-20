package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.*;
import com.observability.session.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionBusinessResultQueryTest {
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final SessionTurnRepository turns = mock(SessionTurnRepository.class);
    private final SessionFactEventRepository facts = mock(SessionFactEventRepository.class);
    private final SessionService service = new SessionService(sessions, turns, mock(SpanRepository.class), facts);
    private final ObjectMapper json = new ObjectMapper();
    private final Session session = Session.builder().systemKey("bank-a").producer("owner-a")
            .sessionId("shared-sid").status("completed").build();

    @Test void queryExposesOnlyDurableScopedBusinessResultWithDemoSourceAndZero() throws Exception {
        setup("1.1", Map.of("business_result_state", "AVAILABLE", "business_result", body()));
        var turn = firstTurn();
        assertThat(turn).containsEntry("status", "completed").containsEntry("businessResultState", "AVAILABLE");
        var body = map(turn.get("businessResult"));
        assertThat(body).containsEntry("scope", "DEMO").containsEntry("summary", "COMPLETED");
        var operation = map(((List<?>)body.get("operations")).get(0));
        assertThat(operation).containsEntry("operationId", "operation-a").containsEntry("toolCallId", "call-a")
                .containsEntry("resultCode", "COMPLETED").containsEntry("codeSource", "TOOL_STATUS")
                .containsEntry("confirmationDecision", "CONFIRMED");
        assertThat(operation).doesNotContainKey("resultReturnedAtUtc");
        assertThat(map(operation.get("receipt")).get("balance")).isEqualTo(0);
        verify(facts).findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc("bank-a", "owner-a", "shared-sid");
        verify(facts, never()).findBySessionIdOrderBySequenceNoAsc(anyString());
    }

    @Test void queryExposesNormalizedResultReturnedAtUtc() throws Exception {
        Map<String,Object> original = body();
        var envelope = new LinkedHashMap<>(original);
        var operation = new LinkedHashMap<>((Map<String,Object>)((List<?>)original.get("operations")).get(0));
        operation.put("result_returned_at_utc", "2026-11-18T01:02:03.1200Z");
        envelope.put("operations", List.of(operation));
        setup("1.1", Map.of("business_result_state", "AVAILABLE", "business_result", envelope));

        var result = map(firstTurn().get("businessResult"));
        var actual = map(((List<?>)result.get("operations")).get(0));
        assertThat(actual).containsEntry("operationId", "operation-a")
                .containsEntry("attempt", 1)
                .containsEntry("resultReturnedAtUtc", "2026-11-18T01:02:03.120Z");
    }

    @Test void partialResultsKeepTheirWaitingStateAndDoNotChangeTheRuntimeOutcome() throws Exception {
        setup("1.1", Map.of("business_result_state", "WAITING_SOURCE", "business_result_reason", "SIGNATURE_INVALID",
                "business_result", body()));
        var turn = firstTurn();
        assertThat(turn).containsEntry("businessResultState", "WAITING_SOURCE")
                .containsEntry("businessResultReason", "SIGNATURE_INVALID").containsEntry("status", "completed");
        assertThat((List<?>)map(turn.get("businessResult")).get("operations")).hasSize(1);
    }

    @Test void authorizedBusinessReceiptKeepsLargeNumericBalanceAsNumber() throws Exception {
        Map<String,Object> original = body();
        var envelope = new LinkedHashMap<>(original);
        var operation = new LinkedHashMap<>((Map<String,Object>)((List<?>)original.get("operations")).get(0));
        operation.put("receipt", Map.of("balance", 13800138000L, "currency", "CNY"));
        envelope.put("operations", List.of(operation));
        setup("1.1", Map.of("business_result_state", "AVAILABLE", "business_result", envelope));

        var result = map(firstTurn().get("businessResult"));
        var receipt = map(((List<?>)result.get("operations")).get(0));
        Object balance = map(receipt.get("receipt")).get("balance");
        assertThat(balance).isInstanceOf(Number.class);
        assertThat(((Number)balance).longValue()).isEqualTo(13800138000L);
    }

    @Test void legacyAnswerAndRuntimeStatusCannotBecomeBusinessEvidence() throws Exception {
        setup("1.0", Map.of("output_summary", "{\"business_result\":\"COMPLETED\"}", "business_result_code", "COMPLETED"));
        assertThat(firstTurn()).containsEntry("businessResultState", "NOT_RECEIVED")
                .containsEntry("businessResultReason", "SAMPLE_NOT_RECEIVED");
        assertThat(firstTurn().get("businessResult")).isNull();
    }

    @Test void unknownVersionAndInvalidObjectAreUnavailableWithoutLeakingTheirContents() throws Exception {
        setup("1.2", Map.of("business_result_state", "AVAILABLE", "business_result", body()));
        assertThat(firstTurn()).containsEntry("businessResultState", "WAITING_SOURCE")
                .containsEntry("businessResultReason", "UNSUPPORTED_VERSION");
        var invalid = new LinkedHashMap<>(body()); invalid.put("raw_answer", "private-raw-answer");
        setup("1.1", Map.of("business_result_state", "AVAILABLE", "business_result", invalid));
        var result = firstTurn();
        assertThat(result).containsEntry("businessResultState", "WAITING_SOURCE")
                .containsEntry("businessResultReason", "INVALID_EXTENSION");
        assertThat(result.get("businessResult")).isNull();
        assertThat(result.toString()).doesNotContain("private-raw-answer");
    }

    @Test void governedPresentationPassesThroughAndInvalidPersistedObjectsDegradeToNull() throws Exception {
        setup("1.1", Map.of("business_result_state", "AVAILABLE",
                "presentation", Map.of("schema_version", "1", "capture_state", "CAPTURED",
                        "segments", List.of(Map.of("kind", "THINK", "offset_ms", 40, "summary", "已收到独立思考事件"),
                                Map.of("kind", "BODY", "offset_ms", 150)),
                        "truncated", false)));
        var turn = firstTurn();
        assertThat(turn.get("presentation")).isInstanceOf(Map.class);
        assertThat(turn.get("presentation").toString()).contains("THINK").doesNotContain("reasoning");

        setup("1.1", Map.of("business_result_state", "AVAILABLE",
                "presentation", Map.of("schema_version", "1", "capture_state", "CAPTURED",
                        "segments", List.of(Map.of("kind", "BODY", "offset_ms", 0, "leak", "x")), "truncated", false)));
        assertThat(firstTurn().get("presentation")).isNull();
    }

    @Test void unauthorizedCompositeIdentityDoesNotReturnAnotherProducersBusinessResults() {
        var resolution = service.resolveSessionForRead("shared-sid", "bank-a", "owner-a",
                new com.observability.security.SystemQueryScope(null, Set.of("bank-b")));
        assertThat(resolution.status()).isEqualTo(SessionService.SessionResolutionStatus.NOT_FOUND);
        assertThat(resolution.detail()).isNull();
        verifyNoInteractions(facts, turns);
    }


    @Test void recommendationCountAndControlledDiagnosticsRemainDistinctOnTheApi() throws Exception {
        for (String reason:List.of("NOT_ENABLED","INVALID_EXTENSION","UNSUPPORTED_RECEIPT_KIND")) {
            setup("1.1",Map.of("business_result_state","WAITING_SOURCE","business_result_reason",reason));
            assertThat(firstTurn()).containsEntry("businessResultReason",reason).containsEntry("businessResultState","WAITING_SOURCE");
            assertThat(firstTurn().get("businessResult")).isNull();
        }
        var operation=new LinkedHashMap<>(map(((List<?>)body().get("operations")).get(0)));
        operation.put("tool_name","recommend_wealth");operation.put("receipt_kind","DEMO_RECOMMENDATION_RESULT_V1");
        operation.put("receipt",Map.of("recommendation_count",2.0));
        var rec=new LinkedHashMap<>(body());rec.put("operations",List.of(operation));
        setup("1.1",Map.of("business_result_state","AVAILABLE","business_result",rec));
        var output=map(firstTurn().get("businessResult"));
        assertThat(map(map(((List<?>)output.get("operations")).get(0)).get("receipt"))).containsExactlyEntriesOf(Map.of("recommendation_count",2));
        operation.put("receipt_kind","FUTURE_V2");setup("1.1",Map.of("business_result_state","AVAILABLE","business_result",rec));
        assertThat(firstTurn()).containsEntry("businessResultReason","UNSUPPORTED_RECEIPT_KIND");
    }
    @SuppressWarnings("unchecked") private Map<String,Object> firstTurn() {
        return ((List<Map<String,Object>>)service.getSessionDetail(session).get("turns")).get(0);
    }
    private void setup(String schema, Map<String,Object> projection) throws Exception {
        when(turns.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc("bank-a", "owner-a", "shared-sid"))
                .thenReturn(List.of(SessionTurn.builder().systemKey("bank-a").producer("owner-a").sessionId("shared-sid")
                        .turnId("turn-a").turnNumber(1).status("completed").build()));
        var event = new SessionEventIngestRequest(schema, "a".repeat(64), "TURN_COMPLETED", Instant.parse("2026-10-23T01:00:00Z"),
                "owner-a", "shared-sid", "turn-a", 1, null, null, null, null, "COMPLETED", null, Map.of());
        var fact = new SessionFactEvent(event, json.writeValueAsString(projection), Instant.now()); fact.assignSystemKey("bank-a");
        when(facts.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc("bank-a", "owner-a", "shared-sid"))
                .thenReturn(List.of(fact));
    }
    private static Map<String,Object> body() {
        var operation = new LinkedHashMap<String,Object>();
        operation.put("operation_id", "operation-a"); operation.put("tool_call_id", "call-a");
        operation.put("attempt", 1); operation.put("tool_name", "query_balance"); operation.put("outcome", "COMPLETED");
        operation.put("result_code", "COMPLETED"); operation.put("code_source", "TOOL_STATUS");
        operation.put("confirmation_decision", "CONFIRMED"); operation.put("receipt_kind", "DEMO_QUERY_RESULT");
        operation.put("receipt", Map.of("balance", 0, "currency", "CNY"));
        return Map.of("schema_version", "1", "scope", "DEMO", "summary", "COMPLETED", "operations", List.of(operation));
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object value) { return (Map<String,Object>) value; }
}
