package com.observability.session;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TrustedOperationReadingTest {

    @Test
    void aCardWithoutAnOperationIdStaysUnlinkedEvenWhenTheToolNameMatches() {
        assertThat(TrustedOperationReading.link(null, "op-1"))
                .isEqualTo(TrustedOperationReading.Link.UNLINKED);
        assertThat(TrustedOperationReading.link("", "op-1"))
                .isEqualTo(TrustedOperationReading.Link.UNLINKED);
        assertThat(TrustedOperationReading.link("op-2", "op-1"))
                .isEqualTo(TrustedOperationReading.Link.REJECTED);
        assertThat(TrustedOperationReading.link("op-1", "op-1"))
                .isEqualTo(TrustedOperationReading.Link.LINKED);
    }

    @Test
    void balanceQueryAndConfirmationAreNotBusinessSuccess() {
        Map<String, Object> query = operation("COMPLETED", "TOOL_STATUS", "COMPLETED", "DEMO_QUERY_RESULT");
        assertThat(TrustedOperationReading.balanceQuery(query)).isTrue();
        assertThat(TrustedOperationReading.businessSuccess(query)).isFalse();

        Map<String, Object> confirmedFailure = operation("FAILED", "TOOL_CODE", "UPSTREAM_ERROR", null);
        confirmedFailure.put("confirmation_decision", "CONFIRMED");
        assertThat(TrustedOperationReading.businessSuccess(confirmedFailure)).isFalse();
        assertThat(TrustedOperationReading.businessCancel(confirmedFailure)).isFalse();
    }

    @Test
    void onlyASimulationReceiptIsSuccessAndOnlyTheConfirmationTrackIsCancel() {
        Map<String, Object> paid = operation("COMPLETED", "TOOL_STATUS", "COMPLETED", "DEMO_SIMULATION_RESULT");
        paid.put("confirmation_decision", "CONFIRMED");
        assertThat(TrustedOperationReading.businessSuccess(paid)).isTrue();
        assertThat(TrustedOperationReading.businessCancel(paid)).isFalse();

        Map<String, Object> cancelled = operation("CANCELLED", "CONFIRMATION_STATUS", "CANCELLED", null);
        cancelled.put("confirmation_decision", "CANCELLED");
        assertThat(TrustedOperationReading.businessCancel(cancelled)).isTrue();
        assertThat(TrustedOperationReading.businessSuccess(cancelled)).isFalse();

        Map<String, Object> bare = operation("CANCELLED", "CONFIRMATION_STATUS", "CANCELLED", null);
        assertThat(TrustedOperationReading.businessCancel(bare)).isFalse();
    }

    private static Map<String, Object> operation(String outcome, String codeSource, String resultCode, String receiptKind) {
        Map<String, Object> operation = new LinkedHashMap<>();
        operation.put("operation_id", "op-1");
        operation.put("tool_call_id", "call-1");
        operation.put("tool_name", "transfer");
        operation.put("outcome", outcome);
        operation.put("code_source", codeSource);
        operation.put("result_code", resultCode);
        if (receiptKind != null) {
            operation.put("receipt_kind", receiptKind);
        }
        return operation;
    }
}
