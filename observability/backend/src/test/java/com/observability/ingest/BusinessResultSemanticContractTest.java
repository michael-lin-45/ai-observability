package com.observability.ingest;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class BusinessResultSemanticContractTest {
    @Test void completedToolStatusRequiresTheApprovedReceipt() {
        var row = operation(); row.remove("receipt_kind"); row.remove("receipt"); rejected(row);
    }
    @Test void completedBalanceRequiresRealBalanceAndCurrency() {
        var row = operation(); row.put("receipt", Map.of("currency", "CNY")); rejected(row);
    }
    @Test void confirmationCancellationCannotBecomeASuccessfulToolResult() {
        var row = operation(); row.put("code_source", "CONFIRMATION_STATUS"); row.put("result_code", "CANCELLED"); rejected(row);
    }
    @Test void toolFailureCodeCannotBeAPlaceholderZero() {
        var row = operation(); row.put("outcome", "FAILED"); row.put("code_source", "TOOL_CODE"); row.put("result_code", "0");
        row.remove("receipt"); row.remove("receipt_kind"); rejected(row);
    }
    @Test void failedSourceCannotClaimACompletedOutcome() {
        var row = operation(); row.put("code_source", "TOOL_CODE"); rejected(row);
    }
    private static void rejected(Map<String,Object> operation) {
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of("schema_version", "1", "scope", "DEMO",
                "summary", "COMPLETED", "operations", List.of(operation))))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("BUSINESS_RESULT_INVALID");
    }
    private static Map<String,Object> operation() {
        var row = new LinkedHashMap<String,Object>(); row.put("operation_id", "op"); row.put("tool_call_id", "call");
        row.put("attempt", 1); row.put("tool_name", "query_balance"); row.put("outcome", "COMPLETED");
        row.put("result_code", "COMPLETED"); row.put("code_source", "TOOL_STATUS");
        row.put("receipt_kind", "DEMO_QUERY_RESULT"); row.put("receipt", Map.of("balance", 0, "currency", "CNY")); return row;
    }
}
