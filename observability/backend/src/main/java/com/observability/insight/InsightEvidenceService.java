package com.observability.insight;

import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.MetricSystemScopes;
import com.observability.service.MetricsQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Read-only deterministic evidence builder. It never asks an LLM to create metric values. */
@Service
public class InsightEvidenceService {

    private final BackendMetricCatalog catalog;
    private final MetricsQueryService metrics;

    /**
     * Optional so unit tests can drive the metric service with a stub port. A missing directory
     * resolves the machine range to empty, which reads nothing instead of reading everything.
     */
    @Autowired(required = false)
    private SystemDirectory systemDirectory;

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
        return query(metricId, from, to, window, statistic, null);
    }

    /**
     * B1-R03 人类路径：证据查询显式携带**授权范围**（收窄后的 applied 集合）。
     * {@code systemKeys == null} 时保持机器路径（目录全集），两者不得互换 ——
     * 人类调用方（洞察引擎/控制器）必须传服务端解析的范围，绝不读「每个系统」。
     */
    public InsightMetricValue query(
            String metricId,
            Instant from,
            Instant to,
            String window,
            Statistic statistic,
            java.util.Collection<String> systemKeys) {
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(metricId);
        MetricDataStatus directoryStatus = descriptor.directoryDataStatus();
        if (directoryStatus != null) {
            return unavailable(
                    descriptor.canonicalMetricId(), from, to,
                    directoryStatus, "catalog");
        }
        MetricQuery query = catalog.governQuery(metricId, null, from, to, window, Map.of());
        if (systemKeys != null) {
            query = query.withGrantedSystemKeys(systemKeys);
        } else {
            // Evidence generation is a machine path: the range comes from the system directory
            // and is attached explicitly, never left for the port to read as "every system".
            query = query.withGrantedSystemKeys(MetricSystemScopes.machineSystemKeys(systemDirectory));
        }
        MetricQueryResult result = metrics.queryGoverned(query);
        if (result == null) {
            return unavailable(
                    descriptor.canonicalMetricId(), from, to,
                    MetricDataStatus.UNAVAILABLE, "metric-query");
        }
        boolean windowAgg = statistic == Statistic.WINDOW_SUM
                || statistic == Statistic.WINDOW_MAX
                || statistic == Statistic.WINDOW_RATE;
        List<MetricPoint> targetPoints = windowAgg ? result.points() : MetricPointStatistics.latestPoints(result.points());
        Double value = MetricPointStatistics.select(targetPoints, statistic);
        long samples = MetricPointStatistics.sampleSize(targetPoints);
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
        P99,
        /** 所选时段内同切片累计（用于请求量、执行次数等计数器）。 */
        WINDOW_SUM,
        /** 所选时段内同切片峰值（用于运行并发数等实时 Gauge）。 */
        WINDOW_MAX,
        /** 所选时段内同切片加权平均比率（用于报错率等比率指标，避免仅看最后 5m 桶掩盖时段内异常）。 */
        WINDOW_RATE
    }
}
