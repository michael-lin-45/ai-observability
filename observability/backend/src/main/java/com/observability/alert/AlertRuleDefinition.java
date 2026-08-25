package com.observability.alert;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** Engine-neutral alert rule contract shared by Prometheus and SQL evaluators. */
public record AlertRuleDefinition(
        String ruleId,
        String metricId,
        Map<String, String> scope,
        Aggregation aggregation,
        Comparator comparator,
        double threshold,
        String window,
        Duration forDuration,
        Severity severity,
        Map<String, String> labels,
        String notificationPolicy,
        String dataSourceStatus,
        boolean enabled,
        String version) {

    private static final Pattern METRIC_ID = Pattern.compile("[A-Z]{2,8}-[0-9]{3}");
    private static final Pattern WINDOW = Pattern.compile("[1-9][0-9]*[smhd]");
    private static final MetricFormula MODEL_ERROR_RATE =
            new MetricFormula("failed_model_calls", "model_calls");

    public AlertRuleDefinition {
        requireText(ruleId, "ruleId");
        requireText(metricId, "metricId");
        requireText(window, "window");
        requireText(notificationPolicy, "notificationPolicy");
        requireText(dataSourceStatus, "dataSourceStatus");
        requireText(version, "version");
        Objects.requireNonNull(aggregation, "aggregation");
        Objects.requireNonNull(comparator, "comparator");
        Objects.requireNonNull(forDuration, "forDuration");
        Objects.requireNonNull(severity, "severity");
        if (!METRIC_ID.matcher(metricId).matches()) {
            throw new IllegalArgumentException("metricId is invalid");
        }
        if (!WINDOW.matcher(window).matches()) {
            throw new IllegalArgumentException("window is invalid");
        }
        if (!Double.isFinite(threshold)) {
            throw new IllegalArgumentException("threshold must be finite");
        }
        if (forDuration.isNegative()) {
            throw new IllegalArgumentException("forDuration must not be negative");
        }
        scope = scope == null ? Map.of() : Map.copyOf(scope);
        labels = labels == null ? Map.of() : Map.copyOf(labels);
    }

    /** Catalog-owned formula semantics; clients cannot substitute session, token or HTTP counts. */
    public Optional<MetricFormula> formula() {
        return "REL-018".equals(metricId) ? Optional.of(MODEL_ERROR_RATE) : Optional.empty();
    }

    public boolean isBreached(double value) {
        return switch (comparator) {
            case GT -> value > threshold;
            case GTE -> value >= threshold;
            case LT -> value < threshold;
            case LTE -> value <= threshold;
            case EQ -> Double.compare(value, threshold) == 0;
        };
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    public enum Aggregation {
        LAST_VALUE,
        SUM,
        COUNT,
        P50,
        P95,
        P99
    }

    public enum Comparator {
        GT,
        GTE,
        LT,
        LTE,
        EQ
    }

    public enum Severity {
        CRITICAL,
        WARNING,
        INFO
    }

    public record MetricFormula(String numeratorSignal, String denominatorSignal) {
        public MetricFormula {
            requireText(numeratorSignal, "numeratorSignal");
            requireText(denominatorSignal, "denominatorSignal");
        }
    }
}
