package com.observability.ingest;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class RecommendationReceiptV1Test {
    static final String KIND = "DEMO_RECOMMENDATION_RESULT_V1";
    static Map<String,Object> op(Object count) {
        var op = new LinkedHashMap<String,Object>();
        op.put("operation_id", "op-rec"); op.put("tool_call_id", "call-rec"); op.put("attempt", 1);
        op.put("tool_name", "recommend_wealth"); op.put("outcome", "COMPLETED");
        op.put("result_code", "COMPLETED"); op.put("code_source", "TOOL_STATUS");
        op.put("receipt_kind", KIND); op.put("receipt", Map.of("recommendation_count", count));
        return op;
    }
    static Map<String,Object> body(Map<String,Object> op) {
        return new LinkedHashMap<>(Map.of("schema_version", "1", "scope", "DEMO", "summary", "COMPLETED", "operations", List.of(op)));
    }
    @Test void canonicalWholeCountsIncludingGsonDouble() {
        for (Object count : List.of(0, 2, 32, 2.0, new java.math.BigDecimal("2.000"))) {
            var result = check(body(op(count)));
            assertThat(result).containsEntry("recommendation_count", new java.math.BigDecimal(count.toString()).intValueExact());
            assertThat(result.keySet()).containsExactly("recommendation_count");
        }
    }
    @Test void badCountTypesAndBoundsReject() {
        for (Object count : List.of(-1, 33, 2.5, "2", true, Double.NaN, Double.POSITIVE_INFINITY, Long.MAX_VALUE)) {
            assertThatThrownBy(() -> check(body(op(count)))).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void missingAndExtraFieldsNeverExtendV1() {
        for (var receipt : List.of(Map.of(), Map.of("recommendation_count",2,"product","x"),
                Map.of("recommendation_count",2,"currency","CNY"), Map.of("balance",2,"currency","CNY"))) {
            var op=op(2); op.put("receipt",receipt);
            assertThatThrownBy(() -> check(body(op))).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void wrongToolScopeOutcomeOrSourceReject() {
        for (String field : List.of("tool_name","outcome","result_code","code_source")) {
            var op=op(2); op.put(field, switch(field) { case "tool_name" -> "query_balance"; case "outcome" -> "FAILED"; case "result_code" -> "OK"; default -> "TOOL_CODE"; });
            assertThatThrownBy(() -> check(body(op))).isInstanceOf(IllegalArgumentException.class);
        }
        var b=body(op(2)); b.put("scope","LIVE");
        assertThatThrownBy(() -> check(b)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void identityMissingAndDuplicateAreNotReceipts() {
        for (String field : List.of("operation_id","tool_call_id","attempt")) {
            var op=op(2); op.remove(field);
            assertThatThrownBy(() -> check(body(op))).isInstanceOf(IllegalArgumentException.class);
        }
        var b=body(op(2)); b.put("operations",List.of(op(2),op(2)));
        assertThatThrownBy(() -> check(b)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void unknownKindIsDistinctFromMalformedKnownKind() {
        var op=op(2); op.put("receipt_kind","FUTURE_V2");
        assertThatThrownBy(() -> check(body(op))).hasMessage("UNSUPPORTED_RECEIPT_KIND");
        assertThatThrownBy(() -> check(body(op(2.5)))).hasMessageMatching("INVALID_EXTENSION|BUSINESS_RESULT_INVALID");
    }
    @Test void oldKindsRemainAndRecommendationCannotBorrowBalance() {
        var old=op(2); old.put("tool_name","query_balance"); old.put("receipt_kind","DEMO_QUERY_RESULT"); old.put("receipt",Map.of("balance",0,"currency","CNY"));
        assertThat(check(body(old))).containsKey("balance");
        old.put("tool_name","recommend_wealth");
        assertThatThrownBy(() -> check(body(old))).isInstanceOf(IllegalArgumentException.class);
        old.put("tool_name","execute_transfer"); old.put("receipt_kind","DEMO_SIMULATION_RESULT"); old.put("receipt",Map.of("amount",1,"currency","CNY","transferId","DEMO-1"));
        assertThat(check(body(old))).containsKey("transferId");
    }
    @Test void controlledDiagnosticsSurviveWithoutInventingOperations() {
        for (String reason : List.of("NOT_ENABLED","UNSUPPORTED_RECEIPT_KIND","INVALID_EXTENSION")) diagnostic(reason);
    }

    @SuppressWarnings("unchecked") static Map<String,Object> check(Map<String,Object> body) {
        var value=BusinessResultProjectionValidator.validate(body);
        return (Map<String,Object>) ((Map<?,?>)((List<?>)value.get("operations")).get(0)).get("receipt");
    }
    static void diagnostic(String reason) {
        assertThat(BusinessResultProjectionValidator.validateEnvelope(Map.of("business_result_state","WAITING_SOURCE","business_result_reason",reason))).isNull();
    }
}
