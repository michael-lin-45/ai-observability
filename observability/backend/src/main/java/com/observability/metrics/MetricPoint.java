package com.observability.metrics;

import java.time.Instant;
import java.util.Map;

/** One governed metric point in catalog units (durations are milliseconds). */
public record MetricPoint(
        Instant timestamp,
        Double value,
        Double count,
        Double sum,
        Double p50,
        Double p95,
        Double p99,
        Map<String, String> tags) {

    public MetricPoint {
        tags = tags == null ? Map.of() : Map.copyOf(tags);
    }
}
