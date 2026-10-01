package com.observability.lifecycle.spi;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Reusable profile for domains whose success is proved by an explicit receipt status and reference.
 * The source adapter must copy these fields from the authoritative raw business response, never
 * synthesize them from HTTP status, SSE envelope success, conversation completion, or agent prose.
 */
public final class ExplicitReceiptOutcomeProfile implements OutcomeProfile {
    private final String businessDomain;
    private final String sourceSchemaVersion;
    private final String statusField;
    private final String receiptRefField;
    private final String successStatus;
    private final String failureStatus;

    public ExplicitReceiptOutcomeProfile(String businessDomain, String sourceSchemaVersion,
                                         String statusField, String receiptRefField,
                                         String successStatus, String failureStatus) {
        this.businessDomain = required(businessDomain, "businessDomain");
        this.sourceSchemaVersion = required(sourceSchemaVersion, "sourceSchemaVersion");
        this.statusField = required(statusField, "statusField");
        this.receiptRefField = required(receiptRefField, "receiptRefField");
        this.successStatus = required(successStatus, "successStatus");
        this.failureStatus = required(failureStatus, "failureStatus");
        if (this.successStatus.equals(this.failureStatus)) {
            throw new IllegalArgumentException("successStatus and failureStatus must differ");
        }
        if (this.statusField.equals(this.receiptRefField)) {
            // 同一字段既当状态又当回执号，会让终态身份随回执内容漂移，成功/失败无法稳定归因。
            throw new IllegalArgumentException("statusField and receiptRefField must differ");
        }
    }

    @Override
    public String businessDomain() {
        return businessDomain;
    }

    @Override
    public String sourceSchemaVersion() {
        return sourceSchemaVersion;
    }

    @Override
    public TerminalOutcome toOutcome(TerminalSignal signal) {
        Objects.requireNonNull(signal, "signal");
        if (!businessDomain.equals(signal.businessDomain())
                || !sourceSchemaVersion.equals(signal.sourceSchemaVersion())) {
            throw new IllegalArgumentException("TERMINAL_SIGNAL_PROFILE_MISMATCH");
        }

        String status = signal.safeFields().get(statusField);
        String receiptRef = optional(signal.safeFields().get(receiptRefField));
        TerminalState state = failureStatus.equals(status) ? TerminalState.FAILED
                : successStatus.equals(status) && receiptRef != null ? TerminalState.SUCCEEDED
                : TerminalState.UNKNOWN_TERMINAL;
        String stableIdentity = String.join("\u0000", businessDomain, sourceSchemaVersion,
                signal.operationId(), signal.attemptId(), state.name(),
                status == null ? "" : status, receiptRef == null ? "" : receiptRef);
        String eventId = "terminal-" + UUID.nameUUIDFromBytes(stableIdentity.getBytes(StandardCharsets.UTF_8));
        return new TerminalOutcome(eventId, signal.operationId(), signal.attemptId(), state,
                signal.terminalSource(), null, null, null, receiptRef,
                signal.occurredAt(), sourceSchemaVersion);
    }

    private static String required(String value, String name) {
        String normalized = optional(value);
        if (normalized == null) throw new IllegalArgumentException(name + " is required");
        return normalized;
    }

    private static String optional(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }
}
