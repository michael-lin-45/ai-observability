package com.observability.lifecycle.spi;

import java.time.Instant;

/** Canonical business terminal fact. Negative durations are preserved for clock-skew accounting. */
public record TerminalOutcome(
        String eventId,
        String operationId,
        String attemptId,
        TerminalState state,
        TerminalSource terminalSource,
        String businessCode,
        String errorClass,
        Long durationMs,
        String receiptRef,
        Instant occurredAt,
        String sourceSchemaVersion) {

    public TerminalOutcome {
        eventId = required(eventId, "eventId");
        operationId = required(operationId, "operationId");
        attemptId = required(attemptId, "attemptId");
        if (state == null) throw new IllegalArgumentException("state is required");
        if (terminalSource == null) throw new IllegalArgumentException("terminalSource is required");
        if (occurredAt == null) throw new IllegalArgumentException("occurredAt is required");
        sourceSchemaVersion = required(sourceSchemaVersion, "sourceSchemaVersion");
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
}
