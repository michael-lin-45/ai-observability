package com.observability.lifecycle.spi;

import java.time.Instant;
import java.util.Map;

/** Canonical lifecycle fact. Attributes supplied here must already be allowlisted and masked. */
public record LifecycleEvent(
        String eventId,
        String operationId,
        String attemptId,
        LifecycleType eventType,
        LifecyclePhase phase,
        String traceId,
        String spanId,
        String sessionId,
        String turnId,
        Instant occurredAt,
        String sourceSchemaVersion,
        Map<String, String> attributes) {

    public LifecycleEvent {
        eventId = required(eventId, "eventId");
        operationId = required(operationId, "operationId");
        attemptId = required(attemptId, "attemptId");
        if (eventType == null) throw new IllegalArgumentException("eventType is required");
        if (phase == null) throw new IllegalArgumentException("phase is required");
        if (occurredAt == null) throw new IllegalArgumentException("occurredAt is required");
        sourceSchemaVersion = required(sourceSchemaVersion, "sourceSchemaVersion");
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
}
