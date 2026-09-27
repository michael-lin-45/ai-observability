package com.observability.metrics;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Hot-query adapter over stable recording rules; application services never build arbitrary PromQL. */
@Slf4j
@Component
public class PrometheusMetricQueryAdapter implements MetricQueryPort {

    private static final String RECORDING_METRIC = "workbuddy:metric:window_value";
    private static final Pattern METRIC_ID = Pattern.compile("[A-Z]{2,8}-[0-9]{3}");
    private static final Pattern WINDOW = Pattern.compile("[1-9][0-9]*[smhd]");
    private static final Pattern LABEL_NAME = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    private final PrometheusRangeClient client;
    private final Clock clock;
    private final Duration freshnessThreshold;
    private final BackendMetricCatalog catalog;

    @Autowired
    public PrometheusMetricQueryAdapter(
            PrometheusRangeClient client,
            @Value("${observability.metrics.freshness-threshold:PT10M}") Duration freshnessThreshold,
            BackendMetricCatalog catalog) {
        this(client, Clock.systemUTC(), freshnessThreshold, catalog);
    }

    PrometheusMetricQueryAdapter(
            PrometheusRangeClient client,
            Clock clock,
            Duration freshnessThreshold) {
        this(client, clock, freshnessThreshold, new BackendMetricCatalog());
    }

    PrometheusMetricQueryAdapter(
            PrometheusRangeClient client,
            Clock clock,
            Duration freshnessThreshold,
            BackendMetricCatalog catalog) {
        this.client = client;
        this.clock = clock;
        this.freshnessThreshold = freshnessThreshold;
        this.catalog = catalog;
    }

    @Override
    public MetricQueryResult query(MetricQuery query) {
        String promql = buildPromql(query);
        MetricDataStatus directoryStatus = catalog.describe(query.metricId()).directoryDataStatus();
        if (directoryStatus != null) {
            return MetricQueryResult.empty(query, directoryStatus, "catalog");
        }
        try {
            List<PrometheusRangeClient.PrometheusSeries> series = client.queryRange(
                    promql, query.from(), query.to(), query.window());
            // 20260829 接线调试: 观察实际 promql 与返回 series（定位 RUN-011 WAITING_SOURCE）
            log.info("[MetricQueryAdapter] metricId={} promql={} seriesCount={} firstLabels={}",
                    query.metricId(), promql, series.size(),
                    series.isEmpty() ? "none" : series.get(0).labels());
            return merge(query, series);
        } catch (MetricSourceUnavailableException e) {
            log.warn("[MetricQueryAdapter] metricId={} range query unavailable errorType={}",
                    query.metricId(), e.getClass().getSimpleName());
            return MetricQueryResult.unavailable(query, "prometheus");
        }
    }

    private MetricQueryResult merge(
            MetricQuery query,
            List<PrometheusRangeClient.PrometheusSeries> series) {
        Map<SeriesPointKey, MutablePoint> byPoint = new LinkedHashMap<>();
        for (PrometheusRangeClient.PrometheusSeries oneSeries : series) {
            if (!query.metricId().equals(oneSeries.labels().get("metric_id"))
                    || !query.window().equals(oneSeries.labels().get("window"))) {
                continue;
            }
            String statistic = oneSeries.labels().get("statistic");
            if (!isKnownStatistic(statistic)) {
                continue;
            }
            Map<String, String> tags = businessLabels(oneSeries.labels());
            for (PrometheusRangeClient.PrometheusSample sample : oneSeries.samples()) {
                SeriesPointKey key = new SeriesPointKey(sample.timestamp(), tags);
                MutablePoint point = byPoint.computeIfAbsent(key, ignored -> new MutablePoint(tags));
                point.set(statistic, sample.value());
            }
        }
        if (byPoint.isEmpty()) {
            return MetricQueryResult.noData(query, "prometheus");
        }
        List<MetricPoint> points = byPoint.entrySet().stream()
                .map(entry -> entry.getValue().freeze(entry.getKey().timestamp()))
                // Recording rules intentionally keep timer count/sum series alive
                // during idle windows.  Those buckets are not observations and
                // must not leak into the governed API as phantom points.
                .filter(MetricPoint::hasObservation)
                .sorted(java.util.Comparator.comparing(MetricPoint::timestamp)
                        .thenComparing(point -> new TreeMap<>(point.tags()).toString()))
                .toList();
        if (points.isEmpty()) {
            return MetricQueryResult.noData(query, "prometheus");
        }
        Instant updatedAt = MetricPoint.lastObservationAt(points);
        if (updatedAt == null) {
            return new MetricQueryResult(
                    query.metricId(), query.canonicalName(), query.window(), points,
                    MetricDataStatus.NO_DATA, null, -1, "prometheus");
        }
        long freshness = Math.max(0, Duration.between(updatedAt, clock.instant()).toSeconds());
        Duration allowedFreshness = catalog.freshnessThreshold(
                query.metricId(), freshnessThreshold);
        MetricDataStatus status = freshness > allowedFreshness.toSeconds()
                ? MetricDataStatus.STALE
                : MetricDataStatus.FRESH;
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                status, updatedAt, freshness, "prometheus");
    }

    private static String buildPromql(MetricQuery query) {
        if (!METRIC_ID.matcher(query.metricId()).matches()) {
            throw new IllegalArgumentException("Invalid metric ID");
        }
        if (!WINDOW.matcher(query.window()).matches()) {
            throw new IllegalArgumentException("Invalid metric window");
        }
        LinkedHashMap<String, String> labels = new LinkedHashMap<>();
        labels.put("metric_id", query.metricId());
        labels.put("window", query.window());
        if (query.systemKey() != null && !query.systemKey().isBlank()) {
            labels.put("system_key", query.systemKey());
        }
        query.tags().forEach((key, value) -> {
            String normalized = key.replace('.', '_');
            if (!LABEL_NAME.matcher(normalized).matches()) {
                throw new IllegalArgumentException("Invalid metric tag name");
            }
            labels.put(normalized, value);
        });
        String selectors = labels.entrySet().stream()
                .map(entry -> entry.getKey() + "=\"" + escapeLabelValue(entry.getValue()) + "\"")
                .collect(java.util.stream.Collectors.joining(","));
        return RECORDING_METRIC + "{" + selectors + "}";
    }

    private static String escapeLabelValue(String value) {
        if (value == null || value.length() > 128 || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid metric tag value");
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static boolean isKnownStatistic(String statistic) {
        return "value".equals(statistic) || "count".equals(statistic) || "sum".equals(statistic)
                || "p50".equals(statistic) || "p95".equals(statistic) || "p99".equals(statistic);
    }

    private static Map<String, String> businessLabels(Map<String, String> labels) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>(labels);
        result.keySet().removeAll(List.of(
                "__name__", "metric_id", "window", "statistic", "instrument",
                "ai_metric_id", "ai_metric_kind", "job", "instance", "exported_job",
                "service_name", "service_version", "deployment_environment_name",
                "otel_scope_name", "otel_scope_version", "otel_scope_schema_url", "platform"));
        String tokenType = result.remove("gen_ai_token_type");
        if (tokenType != null) {
            result.put("gen_ai.token.type", tokenType);
        }
        return Map.copyOf(result);
    }

    private static final class MutablePoint {
        private final Map<String, String> tags;
        private Double value;
        private Double count;
        private Double sum;
        private Double p50;
        private Double p95;
        private Double p99;

        private MutablePoint(Map<String, String> tags) {
            this.tags = tags;
        }

        private void set(String statistic, double sample) {
            switch (statistic) {
                case "value" -> value = sample;
                case "count" -> count = sample;
                case "sum" -> sum = sample;
                case "p50" -> p50 = sample;
                case "p95" -> p95 = sample;
                case "p99" -> p99 = sample;
                default -> { }
            }
        }

        private MetricPoint freeze(Instant timestamp) {
            return new MetricPoint(timestamp, value, count, sum, p50, p95, p99, tags);
        }
    }

    private record SeriesPointKey(Instant timestamp, Map<String, String> tags) {
        private SeriesPointKey {
            tags = Map.copyOf(tags);
        }
    }
}
