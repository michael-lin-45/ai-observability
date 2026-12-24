package com.observability.metrics;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Per-system summary snapshot inside {@link MetricQueryResult#perSystemValues()}.
 * Preserves each system's own governed value, denominator/count, sum, quantiles,
 * data status, and authoritative backend source contract so multi-system UIs and
 * auditors can inspect individual system contributions even when cross-system
 * headline aggregation is blocked ({@code SPLIT_ONLY}) or partial ({@code PARTIAL}).
 */
public record PerSystemMetricValue(
        Double value,
        MetricDataStatus status,
        @JsonInclude(JsonInclude.Include.NON_NULL) Double count,
        @JsonInclude(JsonInclude.Include.NON_NULL) Double sum,
        @JsonInclude(JsonInclude.Include.NON_NULL) String sourceContract,
        @JsonInclude(JsonInclude.Include.NON_NULL) Double p50,
        @JsonInclude(JsonInclude.Include.NON_NULL) Double p90,
        @JsonInclude(JsonInclude.Include.NON_NULL) Double p95,
        @JsonInclude(JsonInclude.Include.NON_NULL) Double p99) {
}
