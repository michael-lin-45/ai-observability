package com.observability.metrics;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Backend-stable metric query; callers never submit PromQL. */
public record MetricQuery(
        String metricId,
        String canonicalName,
        Instant from,
        Instant to,
        String window,
        Map<String, String> tags) {

    public MetricQuery {
        Objects.requireNonNull(metricId, "metricId");
        Objects.requireNonNull(canonicalName, "canonicalName");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(window, "window");
        if (metricId.isBlank() || canonicalName.isBlank() || window.isBlank()) {
            throw new IllegalArgumentException("metricId, canonicalName and window must not be blank");
        }
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }
        tags = tags == null ? Map.of() : Map.copyOf(tags);
    }
}
