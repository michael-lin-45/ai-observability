package com.observability.dto;

import java.time.Instant;
import java.util.List;

/** Stable-ID batch query request; governance and bounds are enforced by the controller/catalog. */
public record MetricBatchQueryRequest(
        List<String> metricIds,
        Instant from,
        Instant to,
        String step,
        String systemKey,
        String displayWindow) {

    public MetricBatchQueryRequest(List<String> metricIds,Instant from,Instant to,String step) {
        this(metricIds, from, to, step, null, null);
    }

    public MetricBatchQueryRequest(List<String> metricIds, Instant from, Instant to, String step, String systemKey) {
        this(metricIds, from, to, step, systemKey, null);
    }

    public MetricBatchQueryRequest {
        metricIds = metricIds == null ? List.of() : List.copyOf(metricIds);
    }
}
