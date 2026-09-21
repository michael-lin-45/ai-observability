package com.observability.security.dto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.SecurityAuditEvent;

import java.time.Instant;
import java.util.Map;

public record SecurityAuditResponse(
        String eventId,
        Instant occurredAt,
        Long actorUserId,
        String actorUsername,
        String action,
        String targetType,
        String targetId,
        String outcome,
        String requestId,
        String clientIp,
        Map<String, Object> details) {

    public static SecurityAuditResponse from(SecurityAuditEvent event, ObjectMapper objectMapper) {
        Map<String, Object> details = Map.of();
        if (event.getDetailsJson() != null && !event.getDetailsJson().isBlank()) {
            try {
                details = objectMapper.readValue(event.getDetailsJson(), new TypeReference<>() { });
            } catch (Exception ignored) {
                details = Map.of();
            }
        }
        return new SecurityAuditResponse(event.getEventId(), event.getOccurredAt(), event.getActorUserId(),
                event.getActorUsername(), event.getAction(), event.getTargetType(), event.getTargetId(),
                event.getOutcome(), event.getRequestId(), event.getClientIp(), details);
    }
}
