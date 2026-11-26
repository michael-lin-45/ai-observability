package com.observability.metrics;

import com.observability.ingest.SystemDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Read-only raw-source diagnostic. Never registered as a governed catalog metric. */
@Component
public class NativeToolSourcePreview implements MetricQueryPort {
    public static final String VERSION = "bank-native-tool-source-v1";
    public static final String SYSTEM = "mobile-bank-jiuwen-java";
    public static final String PRODUCER = "mobile-bank-jiuwen-java-workflow";
    public static final String SCOPE = "bank.native-execution";
    public static final String RAW_NAME = "workbuddy_bank_jiuwen_tool_execution_count_total";
    public static final String SOURCE_ID = "source:bank-native-tool-count";
    public static final Set<String> TOOLS = Set.of("execute_transfer", "recommend_wealth");
    private static final String SOURCE = "prometheus-tool-source-preview";
    private static final Set<String> LABELS = Set.of("__name__", "exported_job", "instance", "job",
            "otel_scope_name", "otel_scope_version", "platform", "producer_id", "service_name", "system_key", "tool_name");
    private final PrometheusRangeClient client;
    private final SystemDirectory directory;
    private final Clock clock;
    private final Duration freshness;

    @Autowired
    public NativeToolSourcePreview(PrometheusRangeClient client, SystemDirectory directory,
            @Value("${observability.metrics.freshness-threshold:PT10M}") Duration freshness) {
        this(client, directory, Clock.systemUTC(), freshness);
    }

    NativeToolSourcePreview(PrometheusRangeClient client, SystemDirectory directory, Clock clock, Duration freshness) {
        this.client = client;
        this.directory = directory;
        this.clock = clock;
        this.freshness = freshness;
    }

    public static MetricQuery request(Instant from, Instant to, String tool, List<String> granted) {
        return new MetricQuery(SOURCE_ID, RAW_NAME, from, to, "15s", Map.of("tool_name", tool), SYSTEM, granted);
    }

    @Override
    public MetricQueryResult query(MetricQuery query) {
        // Resolve permission before validating selectors or touching the source.
        if (!query.readableSystemKeys().equals(List.of(SYSTEM)) || !SYSTEM.equals(query.systemKey())) {
            throw new AccessDeniedException("Explicit registered bank system scope required");
        }
        if (!directory.systemKeyForProducer(PRODUCER).filter(SYSTEM::equals).isPresent()) {
            return MetricQueryResult.unavailable(query, SOURCE);
        }
        String tool = query.tags().get("tool_name");
        if (!SOURCE_ID.equals(query.metricId()) || !RAW_NAME.equals(query.canonicalName())
                || !"15s".equals(query.window()) || query.tags().size() != 1 || tool == null || !TOOLS.contains(tool)
                || query.from() == null || query.to() == null || !query.from().isBefore(query.to())
                || Duration.between(query.from(), query.to()).compareTo(Duration.ofHours(24)) > 0
                || query.to().isAfter(clock.instant())) {
            throw new IllegalArgumentException("Invalid native tool source window or selector");
        }
        String selector = RAW_NAME + "{system_key=\"" + SYSTEM + "\",producer_id=\"" + PRODUCER
                + "\",otel_scope_name=\"" + SCOPE + "\",tool_name=\"" + tool + "\"}";
        try {
            List<PrometheusRangeClient.PrometheusSeries> series = client.queryRange(selector, query.from(), query.to(), "15s");
            if (series.size() > 16) throw new IllegalArgumentException("Source series limit");
            List<MetricPoint> points = new ArrayList<>();
            Set<Map<String, String>> identities = new java.util.HashSet<>();
            for (var item : series) {
                var labels = item.labels();
                if (!SYSTEM.equals(labels.get("system_key")) || !PRODUCER.equals(labels.get("producer_id"))
                        || !SCOPE.equals(labels.get("otel_scope_name")) || !tool.equals(labels.get("tool_name"))
                        || (labels.containsKey("__name__") && !RAW_NAME.equals(labels.get("__name__")))
                        || !LABELS.containsAll(labels.keySet()) || item.samples().size() > 5761 || !identities.add(labels)) {
                    throw new IllegalArgumentException("Source identity or bounds mismatch");
                }
                Map<String, String> safeLabels = new TreeMap<>(labels);
                Instant previous = null;
                for (var sample : item.samples()) {
                    double value = sample.value();
                    if (sample.timestamp() == null || sample.timestamp().isBefore(query.from()) || sample.timestamp().isAfter(query.to())
                            || (previous != null && !previous.isBefore(sample.timestamp()))
                            || !Double.isFinite(value) || value < 0 || value > 9_007_199_254_740_991d || value != Math.rint(value)) {
                        throw new IllegalArgumentException("Invalid raw counter sample");
                    }
                    previous = sample.timestamp();
                    points.add(new MetricPoint(sample.timestamp(), value, null, null, null, null, null, safeLabels, SYSTEM));
                }
            }
            if (points.isEmpty()) return MetricQueryResult.noData(query, SOURCE);
            Instant last = points.stream().map(MetricPoint::timestamp).max(Instant::compareTo).orElseThrow();
            long age = Math.max(0, Duration.between(last, clock.instant()).toSeconds());
            return new MetricQueryResult(SOURCE_ID, RAW_NAME, "15s", points,
                    age > freshness.toSeconds() ? MetricDataStatus.STALE : MetricDataStatus.FRESH, last, age, SOURCE);
        } catch (RuntimeException unavailable) {
            // A partial/foreign response cannot become a healthy numeric source preview.
            return MetricQueryResult.unavailable(query, SOURCE);
        }
    }

    public Preview preview(MetricQuery query) {
        MetricQueryResult result = query(query);
        Map<Map<String, String>, List<Sample>> groups = new LinkedHashMap<>();
        for (MetricPoint point : result.points()) {
            groups.computeIfAbsent(point.tags(), ignored -> new ArrayList<>()).add(new Sample(point.timestamp(), point.value()));
        }
        List<Series> series = new ArrayList<>();
        groups.forEach((labels, samples) -> {
            samples.sort(Comparator.comparing(Sample::timestamp));
            int resets = 0;
            for (int i = 1; i < samples.size(); i++) if (samples.get(i).value() < samples.get(i - 1).value()) resets++;
            series.add(new Series(labels, List.copyOf(samples), resets, "SHARED_OWNER_NOT_ISOLATED"));
        });
        return new Preview(VERSION, SOURCE, RAW_NAME, SYSTEM, PRODUCER, SCOPE, query.tags().get("tool_name"),
                query.from(), query.to(), 15, result.status(), result.sourceUpdatedAt(), List.copyOf(series), false,
                "SAMPLED_CUMULATIVE_NOT_PER_TURN_METRICDATA");
    }

    public record Sample(Instant timestamp, double value) {}
    public record Series(Map<String, String> labels, List<Sample> samples, int observedResets, String ownerBoundary) {}
    public record Preview(String version, String source, String rawMetricName, String systemKey, String producer,
            String scopeName, String toolName, Instant from, Instant to, int stepSeconds, MetricDataStatus status,
            Instant sourceUpdatedAt, List<Series> series, boolean includedInFormalAggregation, String evidenceBoundary) {}
}
