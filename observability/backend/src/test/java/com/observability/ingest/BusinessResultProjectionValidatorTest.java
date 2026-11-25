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
    void acceptsTheApprovedWireSample() {
        Map<String, Object> projection = BusinessResultProjectionValidator.validateEnvelope(Map.of(
            "business_result_state", "AVAILABLE",
            "business_result", Map.of(
                "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
                "operations", List.of(operation("op-1", "call-1", 1, "query_balance",
                    "DEMO_QUERY_RESULT", Map.of("balance", 12800.5, "currency", "CNY"))))));

        assertThat(projection).containsEntry("schema_version", "1").containsEntry("scope", "DEMO");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> operations = (List<Map<String, Object>>) projection.get("operations");
        assertThat(operations).hasSize(1);
        assertThat(operations.get(0)).containsEntry("operation_id", "op-1")
            .containsEntry("tool_call_id", "call-1").containsEntry("attempt", 1)
            .containsEntry("code_source", "TOOL_STATUS")
            .doesNotContainKey("result_returned_at_utc");
    }

    @Test
    void acceptsTheProductExplanationReceiptWithOnlyItsThreeBoundedTextFields() {
        Map<String, Object> canonical = BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(explanationOperation(Map.of(
                "product_code", "P-ALPHA", "document_id", "DOC-V1", "source_version", "2026.11")))));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> operations = (List<Map<String, Object>>) canonical.get("operations");
        assertThat(operations.get(0).get("receipt_kind")).isEqualTo("DEMO_PRODUCT_EXPLANATION_RESULT_V1");
        assertThat(operations.get(0).get("receipt")).isEqualTo(Map.of(
            "product_code", "P-ALPHA", "document_id", "DOC-V1", "source_version", "2026.11"));
    }

    @Test
    void rejectsInvalidProductExplanationBindingAndReceiptShape() {
        Map<String, Object> validReceipt = Map.of(
            "product_code", "P-ALPHA", "document_id", "DOC-V1", "source_version", "2026.11");
        assertInvalidExplanation("LIVE", explanationOperation(validReceipt));

        Map<String, Object> wrongTool = explanationOperation(validReceipt);
        wrongTool.put("tool_name", "recommend_wealth");
        assertInvalidExplanation("DEMO", wrongTool);

        Map<String, Object> wrongOutcome = explanationOperation(validReceipt);
        wrongOutcome.put("outcome", "FAILED");
        wrongOutcome.put("result_code", "TOOL_FAILED");
        wrongOutcome.put("code_source", "TOOL_CODE");
        assertInvalidExplanation("DEMO", wrongOutcome);

        Map<String, Object> wrongCodeSource = explanationOperation(validReceipt);
        wrongCodeSource.put("code_source", "TOOL_CODE");
        wrongCodeSource.put("outcome", "FAILED");
        wrongCodeSource.put("result_code", "TOOL_FAILED");
        assertInvalidExplanation("DEMO", wrongCodeSource);

        assertInvalidExplanation("DEMO", explanationOperation(Map.of(
            "product_code", "P-ALPHA", "document_id", "DOC-V1")));
        Map<String, Object> extra = new LinkedHashMap<>(validReceipt);
        extra.put("recommendation_count", 1);
        assertInvalidExplanation("DEMO", explanationOperation(extra));
        assertInvalidExplanation("DEMO", explanationOperation(Map.of(
            "product_code", 42, "document_id", "DOC-V1", "source_version", "2026.11")));
    }

    @Test
    void rejectsBlankOversizedAndControlCharacterProductExplanationFields() {
        for (String value : List.of("", "  ", "x".repeat(129), "line\nbreak", "control\u0085char")) {
            assertInvalidExplanation("DEMO", explanationOperation(Map.of(
                "product_code", value, "document_id", "DOC-V1", "source_version", "2026.11")));
        }
    }

    @Test
    void existingReceiptKindsRemainAcceptedAndUnknownKindsRemainUnsupported() {
        for (Map<String, Object> op : List.of(
                operation("query", "call-query", 1, "query_balance", "DEMO_QUERY_RESULT",
                    Map.of("balance", 0, "currency", "CNY")),
                operation("transfer", "call-transfer", 1, "transfer", "DEMO_SIMULATION_RESULT",
                    Map.of("amount", 1, "currency", "CNY", "transferId", "TR-1")),
                operation("recommend", "call-recommend", 1, "recommend_wealth", "DEMO_RECOMMENDATION_RESULT_V1",
                    Map.of("recommendation_count", 2)))) {
            BusinessResultProjectionValidator.validate(Map.of("schema_version", "1", "scope", "DEMO",
                "summary", "COMPLETED", "operations", List.of(op)));
        }

        Map<String, Object> unknown = operation("unknown", "call-unknown", 1, "query_balance",
            "FUTURE_V2", Map.of());
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of("schema_version", "1",
            "scope", "DEMO", "summary", "COMPLETED", "operations", List.of(unknown))))
            .hasMessage("UNSUPPORTED_RECEIPT_KIND");
    }

    @Test
    void normalizesOptionalResultReturnedAtUtcAndRejectsMalformedValues() {
        Map<String, Object> withTime = operation("op-1", "call-1", 1, "query_balance",
            "DEMO_QUERY_RESULT", Map.of("balance", 1, "currency", "CNY"));
        withTime.put("result_returned_at_utc", "2026-11-18T01:02:03.1200Z");
        Map<String, Object> canonical = BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED", "operations", List.of(withTime)));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> operations = (List<Map<String, Object>>) canonical.get("operations");
        assertThat(operations.get(0)).containsEntry("operation_id", "op-1")
            .containsEntry("attempt", 1)
            .containsEntry("result_returned_at_utc", "2026-11-18T01:02:03.120Z");

        Map<String, Object> malformed = operation("op-2", "call-2", 1, "query_balance",
            "DEMO_QUERY_RESULT", Map.of("balance", 1, "currency", "CNY"));
        malformed.put("result_returned_at_utc", "2026-11-18T01:02:03");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(malformed))))
            .hasMessage("BUSINESS_RESULT_INVALID");
    }

    @Test
    void rejectsCamelCaseAndObjectLevelState() {
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "state", "AVAILABLE", "summary", "COMPLETED",
            "operations", List.of(Map.of("operationId", "op-1", "codeSource", "TOOL_STATUS")))))
            .hasMessage("BUSINESS_RESULT_INVALID");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(Map.of("operation_id", "op-1", "tool_call_id", "c",
                "attempt", 1, "tool_name", "query_balance", "outcome", "COMPLETED",
                "result_code", "COMPLETED", "code_source", "TOOL_STATUS", "receiptKind", "x")))))
            .hasMessage("BUSINESS_RESULT_INVALID");
    }

    @Test
    void acceptsVerifiedPartialResultsUnderWaitingSource() {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("business_result_state", "WAITING_SOURCE");
        envelope.put("business_result_reason", "SIGNATURE_INVALID");
        envelope.put("business_result", Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "MIXED",
            "operations", List.of(operation("op-1", "call-1", 1, "query_balance",
                "DEMO_QUERY_RESULT", Map.of("balance",0,"currency","CNY")))));

        BusinessResultProjectionValidator.validateEnvelope(envelope);
    }

    @Test
    void refusesIncompleteIdentityNegativeOrFractionalAttemptAndDuplicatePair() {
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(Map.of("operation_id", "op", "code_source", "TOOL_STATUS")))))
            .hasMessage("BUSINESS_RESULT_INVALID");

        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(operation("op", "call", -1, "query_balance", null, null)))))
            .hasMessage("BUSINESS_RESULT_INVALID");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(operation("op", "call", 1.5, "query_balance", null, null)))))
            .hasMessage("BUSINESS_RESULT_INVALID");

        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(
                operation("op", "call", 1, "query_balance", null, null),
                operation("op", "call", 1, "query_balance", null, null)))))
            .hasMessage("BUSINESS_RESULT_INVALID");
    }

    @Test
    void refusesUnapprovedReceiptFieldsAndNonFiniteNumbers() {
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("balance", 1);
        receipt.put("currency", "CNY");
        receipt.put("account", "13800138000");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(operation("op", "call", 1, "query_balance",
                "DEMO_QUERY_RESULT", receipt)))))
            .hasMessage("BUSINESS_RESULT_INVALID");

        Map<String, Object> nan = new LinkedHashMap<>();
        nan.put("balance", Double.NaN);
        nan.put("currency", "CNY");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(operation("op", "call", 1, "query_balance",
                "DEMO_QUERY_RESULT", nan)))))
            .hasMessage("BUSINESS_RESULT_INVALID");
    }

    @Test
    void refusesSeventeenOperationsAndOversizeObjectOrEvent() {
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 17; i++) many.add(operation("op-" + i, "call-" + i, 1, "query_balance", null, null));
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED", "operations", many)))
            .hasMessage("BUSINESS_RESULT_TOO_LARGE");

        Map<String, Object> hugeReceipt = new LinkedHashMap<>();
        hugeReceipt.put("balance", 1);
        hugeReceipt.put("currency", "CNY");
        hugeReceipt.put("transferId", "x".repeat(22 * 1024));
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(operation("op", "call", 1, "query_balance",
                "DEMO_QUERY_RESULT", hugeReceipt)))))
            .hasMessage("BUSINESS_RESULT_INVALID");
    }

    @Test
    void refusesObjectAbove24KiB() {
        String longId = "\u4f59\u989d".repeat(62);
        List<Map<String, Object>> operations = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            Map<String, Object> op = new LinkedHashMap<>();
            op.put("operation_id", longId + i);
            op.put("tool_call_id", longId + i);
            op.put("attempt", 1);
            op.put("tool_name", "\u67e5\u8be2\u4f59\u989d".repeat(16));
            op.put("outcome", "COMPLETED");
            op.put("result_code", "COMPLETED");
            op.put("code_source", "TOOL_STATUS");
            op.put("receipt_kind", "DEMO_SIMULATION_RESULT");
            op.put("receipt", Map.of("amount", 1, "currency", "CNY", "transferId", longId));
            operations.add(op);
        }
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED", "operations", operations)))
            .hasMessage("BUSINESS_RESULT_TOO_LARGE");
    }

    @Test
    void acceptsAllApprovedBusinessCodeSources() {
        for (String source : List.of("TOOL_STATUS", "TOOL_CODE", "REMOTE_ERROR_CODE", "CONFIRMATION_STATUS")) {
            Map<String, Object> operation = operation("op-" + source, "call-" + source, 1,
                "query_balance", null, null);
            String outcome = "TOOL_STATUS".equals(source) ? "COMPLETED"
                : "CONFIRMATION_STATUS".equals(source) ? "CANCELLED" : "FAILED";
            operation.put("outcome", outcome);
            operation.put("code_source", source);
            operation.put("result_code", "TOOL_STATUS".equals(source) ? "COMPLETED"
                : "CONFIRMATION_STATUS".equals(source) ? "CANCELLED" : source + "_CODE");
            if ("TOOL_STATUS".equals(source)) {
                operation.put("receipt_kind", "DEMO_QUERY_RESULT");
                operation.put("receipt", Map.of("balance",0,"currency","CNY"));
            }
            BusinessResultProjectionValidator.validate(Map.of(
                "schema_version", "1", "scope", "DEMO", "summary", outcome,
                "operations", List.of(operation)));
        }
    }

    @Test
    void acceptsFiniteScientificNotation() {
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("balance", 1.0e3);
        receipt.put("currency", "CNY");
        BusinessResultProjectionValidator.validate(Map.of(
            "schema_version", "1", "scope", "DEMO", "summary", "COMPLETED",
            "operations", List.of(operation("op", "call", 1, "query_balance",
                "DEMO_QUERY_RESULT", receipt))));
    }

    @Test
    void outerStateControlsObjectPresenceAndReason() {
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validateEnvelope(Map.of(
            "business_result_state", "AVAILABLE")))
            .hasMessage("BUSINESS_RESULT_INVALID");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validateEnvelope(Map.of(
            "business_result_state", "WAITING_SOURCE", "business_result_reason", "whatever")))
            .hasMessage("BUSINESS_RESULT_INVALID");
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validateEnvelope(Map.of(
            "business_result", Map.of("schema_version", "1"))))
            .hasMessage("BUSINESS_RESULT_INVALID");
    }

    private static Map<String, Object> operation(String operationId, String toolCallId, Object attempt,
            String toolName, String receiptKind, Map<String, Object> receipt) {
        Map<String, Object> operation = new LinkedHashMap<>();
        operation.put("operation_id", operationId);
        operation.put("tool_call_id", toolCallId);
        operation.put("attempt", attempt);
        operation.put("tool_name", toolName);
        operation.put("outcome", "COMPLETED");
        operation.put("result_code", "COMPLETED");
        operation.put("code_source", "TOOL_STATUS");
        if (receiptKind != null) {
            operation.put("receipt_kind", receiptKind);
            operation.put("receipt", receipt);
        }
        return operation;
    }

    private static Map<String, Object> explanationOperation(Map<String, Object> receipt) {
        return operation("explain-1", "call-explain-1", 1, "shared_product_knowledge",
            "DEMO_PRODUCT_EXPLANATION_RESULT_V1", receipt);
    }

    private static void assertInvalidExplanation(String scope, Map<String, Object> operation) {
        assertThatThrownBy(() -> BusinessResultProjectionValidator.validate(Map.of("schema_version", "1",
            "scope", scope, "summary", "COMPLETED", "operations", List.of(operation))))
            .hasMessage("BUSINESS_RESULT_INVALID");
    }
}
