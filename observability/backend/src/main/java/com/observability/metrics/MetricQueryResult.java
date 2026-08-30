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
        String source,
        MetricThresholdStatus thresholdStatus) {

    public MetricQueryResult {
        points = points == null ? List.of() : List.copyOf(points);
        thresholdStatus = thresholdStatus == null
                ? MetricThresholdStatus.UNKNOWN
                : thresholdStatus;
    }

    /** Source-compatible constructor for callers that do not perform threshold evaluation. */
    public MetricQueryResult(
            String metricId,
            String canonicalName,
            String window,
            List<MetricPoint> points,
            MetricDataStatus status,
            Instant sourceUpdatedAt,
            long freshnessSeconds,
            String source) {
        this(metricId, canonicalName, window, points, status, sourceUpdatedAt,
                freshnessSeconds, source, MetricThresholdStatus.UNKNOWN);
    }

    public static MetricQueryResult unavailable(MetricQuery query, String source) {
        return empty(query, MetricDataStatus.UNAVAILABLE, source);
    }

    public static MetricQueryResult noData(MetricQuery query, String source) {
        return empty(query, MetricDataStatus.NO_DATA, source);
    }

    public static MetricQueryResult waitingSource(MetricQuery query, String source) {
        return empty(query, MetricDataStatus.WAITING_SOURCE, source);
    }

    public static MetricQueryResult waitingEvaluation(MetricQuery query, String source) {
        return empty(query, MetricDataStatus.WAITING_EVALUATION, source);
    }

    public static MetricQueryResult waitingExternal(MetricQuery query, String source) {
        return empty(query, MetricDataStatus.WAITING_EXTERNAL, source);
    }

    public static MetricQueryResult notImplemented(MetricQuery query, String source) {
        return empty(query, MetricDataStatus.NOT_IMPLEMENTED, source);
    }

    public static MetricQueryResult empty(
            MetricQuery query,
            MetricDataStatus status,
            String source) {
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), List.of(),
                status, null, -1, source, MetricThresholdStatus.UNKNOWN);
    }

    public MetricQueryResult withSource(String replacementSource) {
        return new MetricQueryResult(
                metricId, canonicalName, window, points, status,
                sourceUpdatedAt, freshnessSeconds, replacementSource, thresholdStatus);
    }

    public MetricQueryResult withThresholdStatus(MetricThresholdStatus replacementStatus) {
        return new MetricQueryResult(
                metricId, canonicalName, window, points, status,
                sourceUpdatedAt, freshnessSeconds, source, replacementStatus);
    }
}
