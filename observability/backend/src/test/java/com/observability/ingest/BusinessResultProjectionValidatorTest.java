package com.observability.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class BusinessResultProjectionValidatorTest {

    @Test
    void acceptsAvailableWithCodeSourceAndKeepsNestedReceipt() {
        Map<String, Object> projection = BusinessResultProjectionValidator.validate(Map.of(
            "scope", "DEMO", "summary", "balance",
            "state", "AVAILABLE",
            "operations", List.of(Map.of(
                "operationId", "op-1", "toolCallId", "call-1", "toolName", "query_balance",
                "attempt", 1, "outcome", "COMPLETED", "codeSource", "TOOL_STATUS",
                "receiptKind", "DEMO_QUERY_RESULT",
                "receipt", Map.of("balance", 100, "currency", "CNY")))));

        assertThat(projection).containsEntry("state", "AVAILABLE").containsEntry("scope", "DEMO");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> operations = (List<Map<String, Object>>) projection.get("operations");
        assertThat(operations).hasSize(1);
        assertThat(operations.get(0)).containsEntry("codeSource", "TOOL_STATUS");
        assertThat(operations.get(0).get("receipt")).isInstanceOf(Map.class);
    }

    @Test
    void acceptsWaitingSourceOnlyWithControlledReasonAndNoOperations() {
        assertThat(BusinessResultProjectionValidator.validate(Map.of(
            "state", "WAITING_SOURCE", "reason", "SIGNATURE_INVALID", "operations", List.of())))
            .containsEntry("reason", "SIGNATURE_INVALID");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "state", "WAITING_SOURCE", "reason", "whatever", "operations", List.of())))
            .hasMessage("BUSINESS_RESULT_INVALID");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "state", "WAITING_SOURCE", "reason", "NO_EXTENSION",
            "operations", List.of(Map.of("operationId", "op", "codeSource", "TOOL_STATUS")))))
            .hasMessage("BUSINESS_RESULT_INVALID");
    }

    @Test
    void refusesUnknownFieldsMissingSourceAndOversize() {
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "state", "AVAILABLE", "scope", "DEMO", "rawBody", "secret",
            "operations", List.of(Map.of("operationId", "op", "codeSource", "TOOL_STATUS")))))
            .hasMessage("BUSINESS_RESULT_INVALID");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "state", "AVAILABLE", "scope", "DEMO",
            "operations", List.of(Map.of("operationId", "op")))))
            .hasMessage("BUSINESS_RESULT_INVALID");

        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            many.add(Map.of("operationId", "op-" + i, "codeSource", "TOOL_STATUS"));
        }
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "state", "AVAILABLE", "scope", "DEMO", "operations", many)))
            .hasMessage("BUSINESS_RESULT_TOO_LARGE");
    }

    @Test
    void refusesDeepOrOversizeReceipt() {
        Map<String, Object> deep = Map.of("level", Map.of("level", Map.of("level",
            Map.of("level", Map.of("level", "x")))));
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "state", "AVAILABLE", "scope", "DEMO",
            "operations", List.of(Map.of("operationId", "op", "codeSource", "TOOL_STATUS", "receipt", deep)))))
            .hasMessage("BUSINESS_RESULT_TOO_LARGE");

        String huge = "x".repeat(513);
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "state", "AVAILABLE", "scope", "DEMO",
            "operations", List.of(Map.of("operationId", "op", "codeSource", "TOOL_STATUS",
                "receipt", Map.of("text", huge))))))
            .hasMessage("BUSINESS_RESULT_TOO_LARGE");
    }
}
