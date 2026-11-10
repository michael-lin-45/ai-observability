package com.observability.session;

import java.util.Map;

/**
 * Read-only view of an already validated business-result operation.
 *
 * <p>A card click, a confirmation prompt and a session interrupt are not inputs.
 * Success is a completed tool receipt of a simulation. Cancellation is the
 * confirmation track's own cancelled status. A balance query stays a query.</p>
 */
public final class TrustedOperationReading {

    public enum Link {
        UNLINKED,
        REJECTED,
        LINKED
    }

    private TrustedOperationReading() {
    }

    /** No operation id on the card means no link. Matching tool names are not a substitute. */
    public static Link link(String cardOperationId, String operationId) {
        if (cardOperationId == null || cardOperationId.isBlank()
                || operationId == null || operationId.isBlank()) {
            return Link.UNLINKED;
        }
        return cardOperationId.equals(operationId) ? Link.LINKED : Link.REJECTED;
    }

    public static boolean balanceQuery(Map<String, Object> operation) {
        return "DEMO_QUERY_RESULT".equals(operation.get("receipt_kind"));
    }

    /** Completed simulation receipt. A confirmed decision or a query balance is not success. */
    public static boolean businessSuccess(Map<String, Object> operation) {
        return "COMPLETED".equals(operation.get("outcome"))
                && "TOOL_STATUS".equals(operation.get("code_source"))
                && "COMPLETED".equals(operation.get("result_code"))
                && "DEMO_SIMULATION_RESULT".equals(operation.get("receipt_kind"));
    }

    /** Exact confirmation-track cancel. A missing decision is not a cancel. */
    public static boolean businessCancel(Map<String, Object> operation) {
        return "CANCELLED".equals(operation.get("outcome"))
                && "CONFIRMATION_STATUS".equals(operation.get("code_source"))
                && "CANCELLED".equals(operation.get("result_code"))
                && "CANCELLED".equals(operation.get("confirmation_decision"));
    }
}
