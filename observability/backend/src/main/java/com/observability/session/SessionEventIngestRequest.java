package com.observability.session;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SessionEventIngestRequest(
        String schemaVersion,
        String eventId,
        String eventType,
        Instant occurredAt,
        String producer,
        String sessionId,
        String turnId,
        long sequence,
        String traceId,
        String graphRunId,
        String resumeOfGraphRunId,
        String graphId,
        String status,
        String payloadRef,
        Map<String, Object> safeProjection) {

    public SessionEventIngestRequest {
        safeProjection = safeProjection == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(safeProjection));
    }
}
