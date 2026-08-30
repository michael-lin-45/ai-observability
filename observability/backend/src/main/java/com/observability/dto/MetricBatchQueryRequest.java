package com.observability.dto;

import java.time.Instant;
import java.util.List;

/** Stable-ID batch query request; governance and bounds are enforced by the controller/catalog. */
public record MetricBatchQueryRequest(
        List<String> metricIds,
        Instant from,
        Instant to,
        String step) {

    public MetricBatchQueryRequest {
        metricIds = metricIds == null ? List.of() : List.copyOf(metricIds);
    }
}
