package com.observability.metrics;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

/** Deterministic evaluator for the two explicitly governed derived-formula shapes. */
@Component
public class DerivedMetricEvaluator {

    public enum Formula {
        RATIO,
        ONE_MINUS_RATIO
    }

    public OptionalDouble ratio(double numerator, double denominator, long minimumSampleCount) {
        if (!Double.isFinite(numerator)
                || !Double.isFinite(denominator)
                || denominator <= 0.0
                || denominator < Math.max(0, minimumSampleCount)) {
            return OptionalDouble.empty();
        }
        double result = numerator / denominator;
        return Double.isFinite(result) ? OptionalDouble.of(result) : OptionalDouble.empty();
    }

    public OptionalDouble complement(double value) {
        if (!Double.isFinite(value) || value < 0.0 || value > 1.0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(1.0 - value);
    }

    public Optional<Formula> resolveFormula(String declaredFormula, List<String> sourceIds) {
        String formula = declaredFormula == null ? "" : declaredFormula.trim();
        List<String> sources = sourceIds == null ? List.of() : sourceIds;
        if ("RATIO".equalsIgnoreCase(formula) && sources.size() == 2) {
            return Optional.of(Formula.RATIO);
        }
        if ("ONE_MINUS_RATIO".equalsIgnoreCase(formula) && sources.size() == 1) {
            return Optional.of(Formula.ONE_MINUS_RATIO);
        }
        if (sources.size() == 1
                && formula.toUpperCase(Locale.ROOT).equals("1 - " + sources.get(0))) {
            return Optional.of(Formula.ONE_MINUS_RATIO);
        }
        return Optional.empty();
    }

    public MetricQueryResult evaluate(
            Formula formula,
            MetricQuery target,
            List<MetricQueryResult> sources,
            Integer minimumSampleCount) {
        List<MetricQueryResult> safeSources = sources == null ? List.of() : List.copyOf(sources);
        String sourceName = "derived:" + safeSources.stream()
                .map(MetricQueryResult::metricId)
                .collect(Collectors.joining(","));
        int expectedSources = formula == Formula.RATIO ? 2 : 1;
        if (safeSources.size() != expectedSources) {
            return MetricQueryResult.notImplemented(target, sourceName);
        }

        MetricDataStatus blockingStatus = safeSources.stream()
                .map(MetricQueryResult::status)
                .filter(status -> status != MetricDataStatus.FRESH)
                .max(Comparator.comparingInt(DerivedMetricEvaluator::statusPriority))
                .orElse(null);
        if (blockingStatus != null) {
            return MetricQueryResult.empty(target, blockingStatus, sourceName);
        }

        List<MetricPoint> latest = safeSources.stream()
                .map(this::singleLatestPoint)
                .toList();
        if (latest.stream().anyMatch(java.util.Objects::isNull)) {
            return MetricQueryResult.noData(target, sourceName);
        }
        long minimum = minimumSampleCount == null ? 0L : Math.max(0, minimumSampleCount.longValue());
        if (formula == Formula.ONE_MINUS_RATIO
                && minimum > 0
                && sampleCount(latest.get(0)) < minimum) {
            return MetricQueryResult.noData(target, sourceName);
        }

        OptionalDouble derived = switch (formula) {
            case RATIO -> ratio(latest.get(0).value(), latest.get(1).value(), minimum);
            case ONE_MINUS_RATIO -> complement(latest.get(0).value());
        };
        if (derived.isEmpty()) {
            return MetricQueryResult.noData(target, sourceName);
        }

        Instant pointTime = latest.stream().map(MetricPoint::timestamp)
                .min(Instant::compareTo).orElseThrow();
        Instant updatedAt = safeSources.stream().map(MetricQueryResult::sourceUpdatedAt)
                .filter(java.util.Objects::nonNull)
                .min(Instant::compareTo).orElse(pointTime);
        long freshness = safeSources.stream().mapToLong(MetricQueryResult::freshnessSeconds)
                .max().orElse(-1L);
        Double count = formula == Formula.RATIO
                ? latest.get(1).value()
                : latest.get(0).count();
        MetricPoint point = new MetricPoint(
                pointTime, derived.getAsDouble(), count, null,
                null, null, null, java.util.Map.of(), target.systemKey());
        return new MetricQueryResult(
                target.metricId(), target.canonicalName(), target.window(), List.of(point),
                MetricDataStatus.FRESH, updatedAt, freshness, sourceName);
    }

    private MetricPoint singleLatestPoint(MetricQueryResult result) {
        if (result.points() == null || result.points().isEmpty()) {
            return null;
        }
        Instant latestTime = result.points().stream().map(MetricPoint::timestamp)
                .max(Instant::compareTo).orElseThrow();
        List<MetricPoint> candidates = result.points().stream()
                .filter(point -> latestTime.equals(point.timestamp()))
                .filter(point -> point.value() != null && Double.isFinite(point.value()))
                .toList();
        return candidates.size() == 1 ? candidates.get(0) : null;
    }

    private static long sampleCount(MetricPoint point) {
        return point.count() == null || !Double.isFinite(point.count())
                ? 0L
                : Math.max(0L, point.count().longValue());
    }

    private static int statusPriority(MetricDataStatus status) {
        return switch (status) {
            case WAITING_EVALUATION -> 80;
            case WAITING_EXTERNAL -> 75;
            case WAITING_SOURCE -> 70;
            case NOT_IMPLEMENTED -> 65;
            case UNAVAILABLE -> 60;
            case STALE -> 50;
            case NO_DATA -> 40;
            case FRESH -> 0;
        };
    }
}
