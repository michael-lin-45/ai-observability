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
        MetricThresholdStatus thresholdStatus,
        @com.fasterxml.jackson.annotation.JsonProperty("source_states")
        java.util.Map<String,MetricDataStatus> sourceStates,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        MetricRangeSummary rangeSummary) {

    public MetricQueryResult {
        points = points == null ? List.of() : List.copyOf(points);
        thresholdStatus = thresholdStatus == null
                ? MetricThresholdStatus.UNKNOWN
                : thresholdStatus;
        sourceStates=sourceStates==null?java.util.Map.of():java.util.Map.copyOf(sourceStates);
    }

    /** Preserve callers compiled against the per-system response shape. */
    public MetricQueryResult(String metricId,String canonicalName,String window,List<MetricPoint> points,
            MetricDataStatus status,Instant sourceUpdatedAt,long freshnessSeconds,String source,
            MetricThresholdStatus thresholdStatus,java.util.Map<String,MetricDataStatus> sourceStates) {
        this(metricId,canonicalName,window,points,status,sourceUpdatedAt,freshnessSeconds,source,thresholdStatus,sourceStates,null);
    }

    /** Preserve the previous canonical constructor while adding per-system evidence states. */
    public MetricQueryResult(String metricId,String canonicalName,String window,List<MetricPoint> points,
            MetricDataStatus status,Instant sourceUpdatedAt,long freshnessSeconds,String source,
            MetricThresholdStatus thresholdStatus) {
        this(metricId,canonicalName,window,points,status,sourceUpdatedAt,freshnessSeconds,source,thresholdStatus,java.util.Map.of());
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
                sourceUpdatedAt, freshnessSeconds, replacementSource, thresholdStatus,sourceStates,rangeSummary);
    }

    public MetricQueryResult withThresholdStatus(MetricThresholdStatus replacementStatus) {
        return new MetricQueryResult(
                metricId, canonicalName, window, points, status,
                sourceUpdatedAt, freshnessSeconds, source, replacementStatus,sourceStates,rangeSummary);
    }
    public MetricQueryResult withSourceStates(java.util.Map<String,MetricDataStatus> states) {
        return new MetricQueryResult(metricId,canonicalName,window,points,status,sourceUpdatedAt,
                freshnessSeconds,source,thresholdStatus,states,rangeSummary);
    }
    public MetricQueryResult withRangeSummary(MetricRangeSummary summary) {
        return new MetricQueryResult(metricId,canonicalName,window,points,status,sourceUpdatedAt,
                freshnessSeconds,source,thresholdStatus,sourceStates,summary);
    }
}
