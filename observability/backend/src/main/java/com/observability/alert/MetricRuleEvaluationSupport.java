package com.observability.alert;

import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryPort;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.MetricSystemScopes;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public final class MetricRuleEvaluationSupport {

    private MetricRuleEvaluationSupport() {
    }

    static RuleEvaluationResult evaluate(
            BackendMetricCatalog catalog,
            MetricQueryPort queryPort,
            AlertRuleDefinition rule,
            Instant at,
            String sourceName,
            SystemDirectory systemDirectory) {
        return evaluateInternal(
                catalog, queryPort, rule, null,
                MetricSystemScopes.machineSystemKeys(systemDirectory), at, sourceName);
    }

    public static RuleEvaluationResult evaluateForSystem(
            BackendMetricCatalog catalog,
            MetricQueryPort queryPort,
            AlertRuleDefinition rule,
            String systemKey,
            Instant at,
            String sourceName) {
        if (systemKey == null || systemKey.isBlank()) {
            throw new IllegalArgumentException("systemKey must not be blank");
        }
        return evaluateInternal(catalog, queryPort, rule, systemKey, List.of(systemKey), at, sourceName);
    }

    private static RuleEvaluationResult evaluateInternal(
            BackendMetricCatalog catalog,
            MetricQueryPort queryPort,
            AlertRuleDefinition rule,
            String systemKey,
            List<String> grantedSystemKeys,
            Instant at,
            String sourceName) {
        Objects.requireNonNull(at, "at");
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(rule.metricId());
        Duration lookback = parseWindow(rule.window());
        Instant from = at.minus(lookback);
        MetricDataStatus directoryStatus = descriptor.directoryDataStatus();
        if (directoryStatus != null) {
            return new RuleEvaluationResult(
                    descriptor.canonicalMetricId(), null, 0, directoryStatus,
                    from, at, null, "catalog");
        }
        // Scheduler-triggered evaluation has no caller, so the range is the registered estate read
        // from the directory and attached explicitly; governed query ports refuse an unresolved range
        // instead of defaulting to "every system" (R-41, I-14).
        MetricQuery query = catalog.governQuery(
                rule.metricId(), null, from, at, rule.window(), rule.scope())
                .withGrantedSystemKeys(grantedSystemKeys);
        if (systemKey != null && !systemKey.isBlank()) {
            query = query.withSystemKey(systemKey);
        }
        MetricQueryResult result = queryPort.query(query);
        if (result == null) {
            return new RuleEvaluationResult(
                    query.metricId(), null, 0, MetricDataStatus.UNAVAILABLE,
                    from, at, null, sourceName);
        }
        List<MetricPoint> latest = latestPoints(result.points());
        Double value = aggregate(latest, rule.aggregation());
        long sampleSize = latest.stream()
                .map(MetricPoint::count)
                .filter(Objects::nonNull)
                .mapToLong(Double::longValue)
                .sum();
        if (sampleSize == 0 && !latest.isEmpty()) {
            sampleSize = latest.size();
        }
        return new RuleEvaluationResult(
                result.metricId(), value, sampleSize, result.status(),
                from, at, result.sourceUpdatedAt(), result.source());
    }

    private static List<MetricPoint> latestPoints(List<MetricPoint> points) {
        if (points == null || points.isEmpty()) {
            return List.of();
        }
        Instant latest = points.stream().map(MetricPoint::timestamp)
                .max(Instant::compareTo).orElseThrow();
        return points.stream().filter(point -> latest.equals(point.timestamp())).toList();
    }

    private static Double aggregate(
            List<MetricPoint> points,
            AlertRuleDefinition.Aggregation aggregation) {
        Function<MetricPoint, Double> selector = switch (aggregation) {
            case LAST_VALUE, SUM -> MetricPoint::value;
            case COUNT -> MetricPoint::count;
            case P50 -> MetricPoint::p50;
            case P95 -> MetricPoint::p95;
            case P99 -> MetricPoint::p99;
        };
        List<Double> values = points.stream().map(selector).filter(Objects::nonNull).toList();
        if (values.isEmpty()) {
            return null;
        }
        if (aggregation == AlertRuleDefinition.Aggregation.SUM
                || aggregation == AlertRuleDefinition.Aggregation.COUNT) {
            return values.stream().mapToDouble(Double::doubleValue).sum();
        }
        // Multiple scoped series are conservatively evaluated by their worst/highest value.
        return values.stream().max(Comparator.naturalOrder()).orElseThrow();
    }

    private static Duration parseWindow(String window) {
        long magnitude = Long.parseLong(window.substring(0, window.length() - 1));
        return switch (window.charAt(window.length() - 1)) {
            case 's' -> Duration.ofSeconds(magnitude);
            case 'm' -> Duration.ofMinutes(magnitude);
            case 'h' -> Duration.ofHours(magnitude);
            case 'd' -> Duration.ofDays(magnitude);
            default -> throw new IllegalArgumentException("unsupported alert window");
        };
    }
}
