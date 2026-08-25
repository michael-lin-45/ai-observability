package com.observability.metrics;

import java.time.Instant;
import java.util.List;

/** Adapter-neutral response used by the UI, alerts and AI-insight evidence. */
public record MetricQueryResult(
        String metricId,
        String canonicalName,
        String window,
        List<MetricPoint> points,
        MetricDataStatus status,
        Instant sourceUpdatedAt,
        long freshnessSeconds,
        String source) {

    public MetricQueryResult {
        points = points == null ? List.of() : List.copyOf(points);
    }

    public static MetricQueryResult unavailable(MetricQuery query, String source) {
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), List.of(),
                MetricDataStatus.UNAVAILABLE, null, -1, source);
    }

    public MetricQueryResult withSource(String replacementSource) {
        return new MetricQueryResult(
                metricId, canonicalName, window, points, status,
                sourceUpdatedAt, freshnessSeconds, replacementSource);
    }
}
