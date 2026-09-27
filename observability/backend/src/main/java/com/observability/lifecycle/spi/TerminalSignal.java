package com.observability.lifecycle.spi;

import java.time.Instant;
import java.util.Map;

/** Transport-normalized evidence. safeFields must be scrubbed before this boundary. */
public record TerminalSignal(
        String businessDomain,
        String sourceSchemaVersion,
        TerminalSource terminalSource,
        String operationId,
        String attemptId,
        Instant occurredAt,
        Map<String, String> safeFields) {

    public TerminalSignal {
        businessDomain = required(businessDomain, "businessDomain");
        sourceSchemaVersion = required(sourceSchemaVersion, "sourceSchemaVersion");
        if (terminalSource == null) throw new IllegalArgumentException("terminalSource is required");
        operationId = required(operationId, "operationId");
        attemptId = required(attemptId, "attemptId");
        if (occurredAt == null) throw new IllegalArgumentException("occurredAt is required");
        safeFields = safeFields == null ? Map.of() : Map.copyOf(safeFields);
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
}
