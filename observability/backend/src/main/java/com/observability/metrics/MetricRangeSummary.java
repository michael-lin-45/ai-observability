package com.observability.metrics;

import java.time.Instant;

/** V1 is an independent received-interval summary, never a replacement for bucket points. */
@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
public record MetricRangeSummary(
        int schemaVersion, String state, String reason, Instant from, Instant to, String systemKey,
        Double value, Double count, Double sum, Instant sourceUpdatedAt, long freshnessSeconds,
        MetricDataStatus dataStatus, String source, String unit, String aggregation, boolean satisfiesCatalogAggregation, String label) {
    static MetricRangeSummary empty(MetricQuery query, String state, String reason) {
        return new MetricRangeSummary(1, state, reason, query.from(), query.to(), query.systemKey(),
                null, null, null, null, -1, null, "sql-range-summary-v1", "ms", "RANGE_MEAN_OVER_RECEIVED_SAMPLES", false, "整范围可复算样本数");
    }
}
