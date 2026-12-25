package com.observability.security.dto;

/**
 * Request body for controlled SUPER_ADMIN resolution of a persisted historical mixed-direct adjudication.
 */
public record HistoricalAdjudicationResolveRequest(
        String decision,
        String reason,
        Long expectedVersion) {
}
