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
    private static final Pattern SYSTEM_KEY = Pattern.compile(com.observability.ingest.SystemIdentifiers.SYSTEM_PATTERN);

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
        // Authorization first: an unresolved grant is refused before any hot-layer call, and an empty
        // grant reads nothing instead of asking Prometheus for every series (R-41, I-14).
        List<String> readable = query.readableSystemKeys();
        if (readable.isEmpty()) {
            return MetricQueryResult.empty(query, MetricDataStatus.NO_DATA, "prometheus-scope-denied");
        }
        String promql = buildPromql(query, readable);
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
            return merge(query, readable, series);
        } catch (MetricSourceUnavailableException e) {
            log.warn("[MetricQueryAdapter] metricId={} range query unavailable errorType={}",
                    query.metricId(), e.getClass().getSimpleName());
            return MetricQueryResult.unavailable(query, "prometheus");
        }
    }

    private MetricQueryResult merge(
            MetricQuery query,
            List<String> readable,
            List<PrometheusRangeClient.PrometheusSeries> series) {
        Map<SeriesPointKey, MutablePoint> byPoint = new LinkedHashMap<>();
        for (PrometheusRangeClient.PrometheusSeries oneSeries : series) {
            if (!query.metricId().equals(oneSeries.labels().get("metric_id"))
                    || !query.window().equals(oneSeries.labels().get("window"))) {
                continue;
            }
            String seriesSystemKey = oneSeries.labels().get("system_key");
            if (seriesSystemKey == null || !readable.contains(seriesSystemKey)) {
                // A series we cannot attribute to a granted system is not evidence: the selector
                // should already have excluded it, so this only catches a source that ignores it.
                continue;
            }
            String statistic = oneSeries.labels().get("statistic");
            if (!isKnownStatistic(statistic)) {
                continue;
            }
            Map<String, String> tags = businessLabels(oneSeries.labels());
            for (PrometheusRangeClient.PrometheusSample sample : oneSeries.samples()) {
                SeriesPointKey key = new SeriesPointKey(sample.timestamp(), tags, seriesSystemKey);
                MutablePoint point = byPoint.computeIfAbsent(key,
                        ignored -> new MutablePoint(tags, seriesSystemKey));
                point.set(statistic, sample.value());
            }
        }
        if (byPoint.isEmpty()) {
            return MetricQueryResult.noData(query, "prometheus");
        }
        // These ratios publish the denominator as count even when terminal coverage is missing.
        boolean timer = catalog.describe(query.metricId()).instrument() == MetricInstrument.TIMER;
        boolean requiresRatioValue = "AGT-002".equals(query.metricId()) || "REL-005".equals(query.metricId());
        List<MetricPoint> points = byPoint.entrySet().stream()
                .map(entry -> entry.getValue().freeze(entry.getKey().timestamp()))
                // Recording rules intentionally keep timer count/sum series alive
                // during idle windows.  Those buckets are not observations and
                // must not leak into the governed API as phantom points.
                .filter(point -> requiresRatioValue
                        ? point.value() != null && Double.isFinite(point.value())
                        : timer ? hasTimerObservation(point) : point.hasObservation())
                .sorted(java.util.Comparator.comparing(MetricPoint::timestamp)
                        .thenComparing(point -> new TreeMap<>(point.tags()).toString())
                        // Cross-system grants keep a deterministic order per attributed system.
                        .thenComparing(point -> String.valueOf(point.systemKey())))
                .toList();
        if (points.isEmpty()) {
            if (timer) {
                log.debug("[MetricQueryAdapter] metricId={} reason=NO_VALID_TIMER_OBSERVATIONS", query.metricId());
            }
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

    /** Count/sum heartbeat series do not prove an observed duration window. */
    private static boolean hasTimerObservation(MetricPoint point) {
        // A supplied population must be positive. An absent count preserves
        // legacy value-only timer rules; zero duration with positive count is valid.
        if (point.count() != null && (!Double.isFinite(point.count()) || point.count() <= 0)) {
            return false;
        }
        return finiteDuration(point.value()) || finiteDuration(point.p50())
                || finiteDuration(point.p95()) || finiteDuration(point.p99());
    }

    private static boolean finiteDuration(Double value) {
        return value != null && Double.isFinite(value) && value >= 0;
    }

    private static String buildPromql(MetricQuery query, List<String> readable) {
        if (!METRIC_ID.matcher(query.metricId()).matches()) {
            throw new IllegalArgumentException("Invalid metric ID");
        }
        if (!WINDOW.matcher(query.window()).matches()) {
            throw new IllegalArgumentException("Invalid metric window");
        }
        List<String> selectors = new ArrayList<>();
        selectors.add(exactSelector("metric_id", query.metricId()));
        selectors.add(exactSelector("window", query.window()));
        // The authorized range is part of the selector, so the hot layer never returns a series
        // outside it. Single-key ranges keep the exact matcher used before this change.
        selectors.add(readable.size() == 1
                ? exactSelector("system_key", readable.get(0))
                : regexSelector("system_key", readable));
        query.tags().forEach((key, value) -> {
            String normalized = key.replace('.', '_');
            if (!LABEL_NAME.matcher(normalized).matches()) {
                throw new IllegalArgumentException("Invalid metric tag name");
            }
            selectors.add(exactSelector(normalized, value));
        });
        return RECORDING_METRIC + "{" + String.join(",", selectors) + "}";
    }

    private static String exactSelector(String label, String value) {
        return label + "=\"" + escapeLabelValue(value) + "\"";
    }

    /**
     * {@code =~} alternation for a multi-system grant. Each key must match the registered-identifier
     * shape. Dots in generic service/system identifiers must be literal in the RE2 matcher;
     * escape that regex first, then escape backslashes for the PromQL string literal.
     */
    private static String regexSelector(String label, List<String> keys) {
        for (String key : keys) {
            if (key == null || !SYSTEM_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("Invalid metric system key");
            }
        }
        String expression = keys.stream().map(key -> key.replace(".", "\\."))
                .collect(java.util.stream.Collectors.joining("|"));
        return label + "=~\"" + expression.replace("\\", "\\\\") + "\"";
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
                "otel_scope_name", "otel_scope_version", "otel_scope_schema_url", "platform",
                "system_key"));
        String tokenType = result.remove("gen_ai_token_type");
        if (tokenType != null) {
            result.put("gen_ai.token.type", tokenType);
        }
        String requestModel = result.remove("gen_ai_request_model");
        if (requestModel != null && !requestModel.isBlank()) {
            result.putIfAbsent("model", requestModel);
        }
        String responseModel = result.remove("gen_ai_response_model");
        if (responseModel != null && !responseModel.isBlank()) {
            result.putIfAbsent("model", responseModel);
        }
        return Map.copyOf(result);
    }

    private static final class MutablePoint {
        private final Map<String, String> tags;
        private final String systemKey;
        private Double value;
        private Double count;
        private Double sum;
        private Double p50;
        private Double p95;
        private Double p99;

        private MutablePoint(Map<String, String> tags, String systemKey) {
            this.tags = tags;
            this.systemKey = systemKey;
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
            return new MetricPoint(timestamp, value, count, sum, p50, p95, p99, tags, systemKey);
        }
    }

    /**
     * A series stays per system: {@code system_key} is part of the point identity so a cross-system
     * grant cannot average two systems into one anonymous point (R-41 requires per-row attribution).
     */
    private record SeriesPointKey(Instant timestamp, Map<String, String> tags, String systemKey) {
        private SeriesPointKey {
            tags = Map.copyOf(tags);
        }
    }
}
