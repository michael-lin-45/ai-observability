package com.observability.metrics;

import com.observability.alert.AlertRuleDefinition;

/** Resolves the published dictionary threshold and comparison direction for an alert rule. */
public final class CatalogAlertThresholds {

    public record Bound(boolean active, double threshold, String operator) {
        public static Bound inactive() {
            return new Bound(false, Double.NaN, "GTE");
        }
    }

    private CatalogAlertThresholds() {}

    public static Bound bind(
            BackendMetricCatalog catalog,
            MetricThresholdEvaluator evaluator,
            String metricId,
            String severity) {
        if (catalog == null || evaluator == null || metricId == null || metricId.isBlank()) {
            return Bound.inactive();
        }
        try {
            MetricThresholdEvaluator.Target target = evaluator.from(catalog.describe(metricId));
            if (!target.active()
                    || target.direction() == MetricThresholdEvaluator.Direction.UNKNOWN
                    || target.warning() == null
                    || target.risk() == null) {
                return Bound.inactive();
            }
            boolean critical = "CRITICAL".equalsIgnoreCase(severity);
            double threshold = critical ? target.risk() : target.warning();
            String operator = target.direction() == MetricThresholdEvaluator.Direction.HIGH_BAD ? "GTE" : "LTE";
            return new Bound(true, threshold, operator);
        } catch (RuntimeException ignored) {
            return Bound.inactive();
        }
    }

    public static AlertRuleDefinition.Comparator comparator(String operator) {
        return switch (operator == null ? "GTE" : operator.toUpperCase()) {
            case "GT" -> AlertRuleDefinition.Comparator.GT;
            case "LT" -> AlertRuleDefinition.Comparator.LT;
            case "LTE" -> AlertRuleDefinition.Comparator.LTE;
            default -> AlertRuleDefinition.Comparator.GTE;
        };
    }

    public static boolean sameDirection(String current, String bound) {
        if (current == null) {
            return false;
        }
        return switch (current.trim().toUpperCase(java.util.Locale.ROOT)) {
            case ">", "GT", ">=", "GTE" -> "GTE".equals(bound);
            case "<", "LT", "<=", "LTE" -> "LTE".equals(bound);
            default -> false;
        };
    }
}
