package com.observability.alert;

import com.observability.metrics.MetricDataStatus;

import java.time.Instant;
import java.util.Objects;

/** Evidence returned by an alert evaluator; absent data is represented by status, never numeric zero. */
public record RuleEvaluationResult(
        String metricId,
        Double value,
        long sampleSize,
        MetricDataStatus status,
        Instant windowStart,
        Instant windowEnd,
        Instant sourceUpdatedAt,
        String source) {

    public RuleEvaluationResult {
        Objects.requireNonNull(metricId, "metricId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(windowStart, "windowStart");
        Objects.requireNonNull(windowEnd, "windowEnd");
        source = source == null || source.isBlank() ? "unknown" : source;
        if (sampleSize < 0 || windowStart.isAfter(windowEnd)) {
            throw new IllegalArgumentException("invalid rule evaluation evidence");
        }
        if (value != null && !Double.isFinite(value)) {
            throw new IllegalArgumentException("rule evaluation value must be finite");
        }
    }

    public boolean hasFreshNumericEvidence() {
        return status == MetricDataStatus.FRESH && value != null;
    }
}
