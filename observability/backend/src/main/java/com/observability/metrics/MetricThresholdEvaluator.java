package com.observability.metrics;

import org.springframework.stereotype.Component;

import java.util.Locale;

/** Evaluates only complete, structured thresholds; descriptive targets stay UNKNOWN. */
@Component
public class MetricThresholdEvaluator {

    public enum Direction {
        HIGH_BAD,
        LOW_BAD,
        UNKNOWN
    }

    public record Target(
            boolean active,
            Direction direction,
            Double warning,
            Double risk,
            boolean inclusive) {

        public static Target activeHighBad(double warning, double risk) {
            return new Target(true, Direction.HIGH_BAD, warning, risk, true);
        }

        public static Target activeLowBad(double warning, double risk) {
            return new Target(true, Direction.LOW_BAD, warning, risk, true);
        }

        public static Target inactive() {
            return new Target(false, Direction.UNKNOWN, null, null, true);
        }
    }

    public MetricThresholdStatus evaluate(Target target, double value) {
        if (target == null
                || !target.active()
                || target.direction() == Direction.UNKNOWN
                || target.warning() == null
                || target.risk() == null
                || !Double.isFinite(value)
                || !Double.isFinite(target.warning())
                || !Double.isFinite(target.risk())) {
            return MetricThresholdStatus.UNKNOWN;
        }
        if (target.direction() == Direction.HIGH_BAD) {
            if (target.risk() < target.warning()) {
                return MetricThresholdStatus.UNKNOWN;
            }
            if (upperBreach(value, target.risk(), target.inclusive())) {
                return MetricThresholdStatus.RISK;
            }
            return upperBreach(value, target.warning(), target.inclusive())
                    ? MetricThresholdStatus.WARN
                    : MetricThresholdStatus.OK;
        }
        if (target.risk() > target.warning()) {
            return MetricThresholdStatus.UNKNOWN;
        }
        if (lowerBreach(value, target.risk(), target.inclusive())) {
            return MetricThresholdStatus.RISK;
        }
        return lowerBreach(value, target.warning(), target.inclusive())
                ? MetricThresholdStatus.WARN
                : MetricThresholdStatus.OK;
    }

    public Target from(BackendMetricCatalog.MetricDescriptor descriptor) {
        if (descriptor == null
                || descriptor.targetStatus() != BackendMetricCatalog.TargetStatus.ACTIVE) {
            return Target.inactive();
        }
        Direction direction = direction(descriptor.direction(), descriptor.thresholdOperator());
        Double warning = number(descriptor.warningThreshold());
        Double risk = number(descriptor.riskThreshold());
        boolean inclusive = descriptor.thresholdOperator()
                != BackendMetricCatalog.ThresholdOperator.GT
                && descriptor.thresholdOperator() != BackendMetricCatalog.ThresholdOperator.LT;
        return new Target(true, direction, warning, risk, inclusive);
    }

    public static Direction resolveDirection(
            String rawDirection,
            BackendMetricCatalog.ThresholdOperator operator) {
        return direction(rawDirection, operator);
    }

    public static Double parseThresholdNumber(String raw) {
        return number(raw);
    }

    private static Direction direction(
            String rawDirection,
            BackendMetricCatalog.ThresholdOperator operator) {
        String value = rawDirection == null ? "" : rawDirection.trim().toUpperCase(Locale.ROOT);
        if (value.contains("HIGH_BAD") || value.contains("越低越好") || value.startsWith("↓")) {
            return Direction.HIGH_BAD;
        }
        if (value.contains("LOW_BAD") || value.contains("越高越好") || value.startsWith("↑")) {
            return Direction.LOW_BAD;
        }
        return switch (operator) {
            case GTE, GT -> Direction.LOW_BAD;
            case LTE, LT -> Direction.HIGH_BAD;
            case NONE -> Direction.UNKNOWN;
        };
    }

    private static Double number(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().replace(",", "");
        boolean percent = value.endsWith("%");
        if (percent) {
            value = value.substring(0, value.length() - 1).trim();
        }
        try {
            double parsed = Double.parseDouble(value);
            return percent ? parsed / 100.0 : parsed;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean upperBreach(double value, double threshold, boolean inclusive) {
        return inclusive ? value >= threshold : value > threshold;
    }

    private static boolean lowerBreach(double value, double threshold, boolean inclusive) {
        return inclusive ? value <= threshold : value < threshold;
    }
}
