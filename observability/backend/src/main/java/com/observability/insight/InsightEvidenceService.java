package com.observability.insight;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.service.MetricsQueryService;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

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
        MetricDataStatus directoryStatus = descriptor.directoryDataStatus();
        if (directoryStatus != null) {
            return unavailable(
                    descriptor.canonicalMetricId(), from, to,
                    directoryStatus, "catalog");
        }
        MetricQuery query = catalog.governQuery(metricId, null, from, to, window, Map.of());
        MetricQueryResult result = metrics.queryGoverned(query);
        if (result == null) {
            return unavailable(
                    descriptor.canonicalMetricId(), from, to,
                    MetricDataStatus.UNAVAILABLE, "metric-query");
        }
        List<MetricPoint> latest = MetricPointStatistics.latestPoints(result.points());
        Double value = MetricPointStatistics.select(latest, statistic);
        long samples = MetricPointStatistics.sampleSize(latest);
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

    public enum Statistic {
        LAST_VALUE,
        COUNT,
        SUM,
        P50,
        P95,
        P99
    }
}
