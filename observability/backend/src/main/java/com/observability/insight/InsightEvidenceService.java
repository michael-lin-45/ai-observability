package com.observability.insight;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.service.MetricsQueryService;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** Read-only deterministic evidence builder. It never asks an LLM to create metric values. */
@Service
public class InsightEvidenceService {

    private final BackendMetricCatalog catalog;
    private final MetricsQueryService metrics;

    public InsightEvidenceService(BackendMetricCatalog catalog, MetricsQueryService metrics) {
        this.catalog = catalog;
        this.metrics = metrics;
    }

    public InsightMetricValue query(
            String metricId,
            Instant from,
            Instant to,
            String window,
            Statistic statistic) {
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(metricId);
        if (descriptor.requiresExternalSource()) {
            return unavailable(
                    descriptor.canonicalMetricId(), from, to,
                    MetricDataStatus.WAITING_SOURCE, "catalog");
        }
        if ("NOT_IMPLEMENTED".equals(descriptor.status())) {
            return unavailable(
                    descriptor.canonicalMetricId(), from, to,
                    MetricDataStatus.NOT_IMPLEMENTED, "catalog");
        }
        MetricQuery query = catalog.governQuery(metricId, null, from, to, window, Map.of());
        MetricQueryResult result = metrics.queryGoverned(query);
        if (result == null) {
            return unavailable(
                    descriptor.canonicalMetricId(), from, to,
                    MetricDataStatus.UNAVAILABLE, "metric-query");
        }
        List<MetricPoint> latest = latestPoints(result.points());
        Double value = select(latest, statistic);
        long samples = latest.stream().map(MetricPoint::count)
                .filter(Objects::nonNull).mapToLong(Double::longValue).sum();
        if (samples == 0 && !latest.isEmpty()) {
            samples = latest.size();
        }
        InsightEvidence evidence = new InsightEvidence(
                List.of(descriptor.canonicalMetricId()), samples, from, to,
                result.status(), result.source(), result.sourceUpdatedAt(), Map.of(), Map.of());
        return new InsightMetricValue(value, evidence);
    }

    private static InsightMetricValue unavailable(
            String metricId,
            Instant from,
            Instant to,
            MetricDataStatus status,
            String source) {
        return new InsightMetricValue(null, new InsightEvidence(
                List.of(metricId), 0, from, to, status, source, null, Map.of(), Map.of()));
    }

    private static List<MetricPoint> latestPoints(List<MetricPoint> points) {
        if (points == null || points.isEmpty()) {
            return List.of();
        }
        Instant latest = points.stream().map(MetricPoint::timestamp)
                .max(Instant::compareTo).orElseThrow();
        return points.stream().filter(point -> latest.equals(point.timestamp())).toList();
    }

    private static Double select(List<MetricPoint> points, Statistic statistic) {
        Function<MetricPoint, Double> selector = switch (statistic) {
            case LAST_VALUE -> MetricPoint::value;
            case COUNT -> MetricPoint::count;
            case SUM -> MetricPoint::sum;
            case P50 -> MetricPoint::p50;
            case P95 -> MetricPoint::p95;
            case P99 -> MetricPoint::p99;
        };
        return points.stream().map(selector).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
    }

    public enum Statistic {
        LAST_VALUE,
        COUNT,
        SUM,
        P50,
        P95,
        P99
    }
}
