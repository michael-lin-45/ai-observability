package com.observability.metrics;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        @JsonProperty("source_states")
        Map<String, MetricDataStatus> sourceStates,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        MetricRangeSummary rangeSummary,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String coverage,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Double aggregatedValue,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Double partialValue,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        List<String> contributingSystems,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Map<String, String> missingSystems,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Map<String, PerSystemMetricValue> perSystemValues,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String reason,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String ruleVersion,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String aggregationMethod,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Double perSystemSumHint) {

    public MetricQueryResult {
        points = points == null ? List.of() : List.copyOf(points);
        thresholdStatus = thresholdStatus == null
                ? MetricThresholdStatus.UNKNOWN
                : thresholdStatus;
        sourceStates = sourceStates == null ? Map.of() : Map.copyOf(sourceStates);
        contributingSystems = contributingSystems == null ? null : List.copyOf(contributingSystems);
        missingSystems = missingSystems == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(missingSystems));
        perSystemValues = perSystemValues == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(perSystemValues));
    }

    /** Preserve callers compiled against the rangeSummary response shape. */
    public MetricQueryResult(String metricId, String canonicalName, String window, List<MetricPoint> points,
            MetricDataStatus status, Instant sourceUpdatedAt, long freshnessSeconds, String source,
            MetricThresholdStatus thresholdStatus, Map<String, MetricDataStatus> sourceStates,
            MetricRangeSummary rangeSummary) {
        this(metricId, canonicalName, window, points, status, sourceUpdatedAt, freshnessSeconds, source,
                thresholdStatus, sourceStates, rangeSummary,
                null, null, null, null, null, null, null, null, null, null);
    }

    /** Preserve callers compiled against the per-system response shape. */
    public MetricQueryResult(String metricId, String canonicalName, String window, List<MetricPoint> points,
            MetricDataStatus status, Instant sourceUpdatedAt, long freshnessSeconds, String source,
            MetricThresholdStatus thresholdStatus, Map<String, MetricDataStatus> sourceStates) {
        this(metricId, canonicalName, window, points, status, sourceUpdatedAt, freshnessSeconds, source,
                thresholdStatus, sourceStates, null);
    }

    /** Preserve the previous canonical constructor while adding per-system evidence states. */
    public MetricQueryResult(String metricId, String canonicalName, String window, List<MetricPoint> points,
            MetricDataStatus status, Instant sourceUpdatedAt, long freshnessSeconds, String source,
            MetricThresholdStatus thresholdStatus) {
        this(metricId, canonicalName, window, points, status, sourceUpdatedAt, freshnessSeconds, source,
                thresholdStatus, Map.of());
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
                sourceUpdatedAt, freshnessSeconds, replacementSource, thresholdStatus, sourceStates, rangeSummary,
                coverage, aggregatedValue, partialValue, contributingSystems, missingSystems, perSystemValues,
                reason, ruleVersion, aggregationMethod, perSystemSumHint);
    }

    public MetricQueryResult withThresholdStatus(MetricThresholdStatus replacementStatus) {
        return new MetricQueryResult(
                metricId, canonicalName, window, points, status,
                sourceUpdatedAt, freshnessSeconds, source, replacementStatus, sourceStates, rangeSummary,
                coverage, aggregatedValue, partialValue, contributingSystems, missingSystems, perSystemValues,
                reason, ruleVersion, aggregationMethod, perSystemSumHint);
    }

    public MetricQueryResult withSourceStates(Map<String, MetricDataStatus> states) {
        return new MetricQueryResult(metricId, canonicalName, window, points, status, sourceUpdatedAt,
                freshnessSeconds, source, thresholdStatus, states, rangeSummary,
                coverage, aggregatedValue, partialValue, contributingSystems, missingSystems, perSystemValues,
                reason, ruleVersion, aggregationMethod, perSystemSumHint);
    }

    public MetricQueryResult withRangeSummary(MetricRangeSummary summary) {
        return new MetricQueryResult(metricId, canonicalName, window, points, status, sourceUpdatedAt,
                freshnessSeconds, source, thresholdStatus, sourceStates, summary,
                coverage, aggregatedValue, partialValue, contributingSystems, missingSystems, perSystemValues,
                reason, ruleVersion, aggregationMethod, perSystemSumHint);
    }

    public MetricQueryResult withAggregation(
            String coverage,
            Double aggregatedValue,
            Double partialValue,
            List<String> contributingSystems,
            Map<String, String> missingSystems,
            Map<String, PerSystemMetricValue> perSystemValues,
            String reason,
            String ruleVersion,
            String aggregationMethod,
            Double perSystemSumHint) {
        return new MetricQueryResult(metricId, canonicalName, window, points, status, sourceUpdatedAt,
                freshnessSeconds, source, thresholdStatus, sourceStates, rangeSummary,
                coverage, aggregatedValue, partialValue, contributingSystems, missingSystems, perSystemValues,
                reason, ruleVersion, aggregationMethod, perSystemSumHint);
    }
}
