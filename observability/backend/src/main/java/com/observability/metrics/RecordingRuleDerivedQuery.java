package com.observability.metrics;

import java.time.Instant;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * SQL/source fallback for Prometheus recording-rule ratios that have no
 * {@code metric_fact} of their own. Source queries keep their governed tags
 * (for example {@code result=completed} on RUN-002).
 */
public final class RecordingRuleDerivedQuery {

    /** Internal source keys used only by the SQL raw-fact projection; never exposed in the catalog API. */
    public static final String RAW_LLM_CALL_STARTED = LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID;
    public static final String RAW_LLM_CALL_FAILED = LlmLifecycleProjection.RAW_CALL_FAILED_METRIC_ID;

    static final Set<String> METRIC_IDS = Set.of(
            "AGT-002", "REL-001", "REL-005", "REL-018", "RUN-014", "RUN-024");

    /** Ratio metrics whose canonical unit is a fraction displayed as a percent. */
    private static final Set<String> BOUNDED_RATIO_METRICS = Set.of(
            "AGT-002", "REL-005", "REL-018");

    private final BackendMetricCatalog catalog;
    private final DerivedMetricEvaluator evaluator;

    public RecordingRuleDerivedQuery(BackendMetricCatalog catalog, DerivedMetricEvaluator evaluator) {
        this.catalog = catalog;
        this.evaluator = evaluator;
    }

    public static boolean supports(String metricId) {
        return metricId != null && METRIC_IDS.contains(metricId);
    }

    public static boolean isRawSource(String metricId) {
        return RAW_LLM_CALL_STARTED.equals(metricId) || RAW_LLM_CALL_FAILED.equals(metricId);
    }

    public MetricQueryResult evaluate(
            MetricQuery query,
            Function<MetricQuery, MetricQueryResult> sources) {
        if (query == null || !supports(query.metricId()) || sources == null || catalog == null) {
            return MetricQueryResult.noData(query, "sql-derived");
        }
        if(query.hasResolvedSystemScope() && query.systemKey()==null) {
            return ScopedMetricQueryResults.queryEachSystem(query, scoped -> evaluate(scoped,sources));
        }
        return switch (query.metricId()) {
            case "AGT-002" -> ratioCountOverValue(
                    query, sources, "RUN-002", Map.of("result", "completed"), "AGT-001", true);
            case "REL-005" -> ratioCountOverValue(
                    query, sources, "RUN-002", Map.of("result", "error"), "REL-016", true);
            case "REL-001" -> rel001(query, sources);
            case "REL-018" -> rel018(query, sources);
            case "RUN-014" -> sumRequired(query, sources, "RUN-011", "RUN-012");
            case "RUN-024" -> run024(query, sources);
            default -> MetricQueryResult.noData(query, "sql-derived");
        };
    }

    /**
     * REL-001 = max 1-minute request rate observed in each 5-minute output bucket.
     * REL-016 is a counter, so points at the same timestamp are first combined across
     * label series, then divided by the one-minute interval.  A real zero remains a
     * valid point; an entirely empty source remains NO_DATA.
     */
    private MetricQueryResult rel001(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        Duration outputWindow = parseWindow(target.window());
        MetricQuery sourceQuery = sourceQuery(
                target, "REL-016", target.tags(), "1m", target.from().minus(outputWindow));
        MetricQueryResult requests = sources.apply(sourceQuery);
        if (!isUsable(requests)) {
            return MetricQueryResult.noData(target, sourceName(requests, requests));
        }

        Map<Instant, Double> requestCounts = new LinkedHashMap<>();
        for (MetricPoint point : requests.points()) {
            if (point.timestamp() == null) {
                continue;
            }
            Double value = finite(point.value())
                    ? point.value()
                    : (finite(point.count()) ? point.count() : null);
            if (finite(value)) {
                requestCounts.merge(point.timestamp(), value, Double::sum);
            }
        }

        List<MetricPoint> peaks = new ArrayList<>();
        for (Instant evaluationTime : evaluationTimes(target.from(), target.to(), outputWindow)) {
            Double peakCount = null;
            Instant windowStart = evaluationTime.minus(outputWindow);
            for (Map.Entry<Instant, Double> entry : requestCounts.entrySet()) {
                Instant sampleTime = entry.getKey();
                // A minute point is labelled by its end time; the left boundary belongs to the prior window.
                if (sampleTime.isAfter(evaluationTime) || !sampleTime.isAfter(windowStart)) {
                    continue;
                }
                peakCount = peakCount == null
                        ? entry.getValue()
                        : Math.max(peakCount, entry.getValue());
            }
            if (finite(peakCount)) {
                peaks.add(new MetricPoint(
                        evaluationTime, peakCount / 60.0, null, null,
                        null, null, null, Map.of()));
            }
        }
        if (peaks.isEmpty()) {
            return MetricQueryResult.noData(target, sourceName(requests, requests));
        }
        return derivedResult(target, peaks, requests, requests);
    }

    /**
     * REL-018 = failed/empty LLM calls divided by started calls.  The source
     * callback is backed by LLM spans when SQL is the selected query source;
     * Prometheus remains the primary source when its recording rule is fresh.
     */
    private MetricQueryResult rel018(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        // Span lifecycle is not a counter operand. Both signals must come from persisted source facts.
        MetricQueryResult started = sources.apply(rawSourceQuery(target, RAW_LLM_CALL_STARTED));
        MetricQueryResult failed = sources.apply(rawSourceQuery(target, RAW_LLM_CALL_FAILED));
        return ratioSeries(target, failed, started, false, true);
    }

    private MetricQueryResult ratioCountOverValue(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources,
            String numeratorId,
            Map<String, String> numeratorTags,
            String denominatorId,
            boolean zeroIfNumeratorAbsent) {
        MetricQueryResult numerator = sources.apply(sourceQuery(target, numeratorId, numeratorTags));
        MetricQueryResult denominator = sources.apply(sourceQuery(target, denominatorId, Map.of()));
        // SDK_ROOT_TASK_START_V1 has no paired whole-Root terminal source yet.
        // RUN-002 is a turn duration: even same-system/agent outcomes cannot prove a Root Run ended.
        // Public entrypoint tags may only force refusal here; they never authorize a terminal.
        if ("AGT-002".equals(target.metricId()) && isUsable(denominator)
                && denominator.points().stream().anyMatch(point ->
                    "sdk_root_task".equals(point.tags().get("entrypoint"))
                    && finite(point.value()) && point.value() > 0)) {
            return MetricQueryResult.noData(target, "sql-derived-root-task-terminal-unverified");
        }

        // SDK_QUERY_HTTP_TURN_V1 covers MVC query responses, not every admitted input.
        // Public endpoint tags only deny a ratio; matching counts cannot prove coverage.
        if ("mobile-bank-jiuwen-java".equals(target.systemKey())) {
            MetricQueryResult turns = sources.apply(sourceQuery(target, "RUN-002", Map.of()));
            if (isUsable(turns) && turns.points().stream().anyMatch(point ->
                    Set.of("/query", "/v1/query").contains(point.tags().getOrDefault("endpoint", "")))) {
                return MetricQueryResult.noData(target, "sql-derived-sdk-query-turn-coverage-unverified");
            }
        }

        // A missing result series is not evidence that terminal observation exists.
        // Only known *other* outcomes in the same system/bucket may witness a real zero.
        List<MetricQueryResult> zeroWitnesses = new ArrayList<>();
        if (zeroIfNumeratorAbsent && isUsable(denominator)
                && denominator.points().stream().anyMatch(point -> {
                    Double value = valueAt(denominator, point.timestamp(), false);
                    return finite(value) && value > 0 && !finite(valueAt(numerator, point.timestamp(), true));
                })) {
            String selectedResult = numeratorTags.get("result");
            for (String result : List.of("completed", "error", "cancelled")) {
                if (!result.equals(selectedResult)) {
                    zeroWitnesses.add(sources.apply(sourceQuery(target, numeratorId, Map.of("result", result))));
                }
            }
        }
        return ratioSeries(target, numerator, denominator, true, zeroIfNumeratorAbsent, zeroWitnesses);
    }

    private MetricQueryResult run024(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        MetricQueryResult periodTokens = sources.apply(sourceQuery(target, "RUN-014", Map.of()));
        if (!hasPositiveValue(periodTokens)) {
            periodTokens = sumRequired(target, sources, "RUN-011", "RUN-012");
        }
        MetricQueryResult turns = sources.apply(sourceQuery(target, "REL-016", Map.of()));
        return ratioSeries(target, periodTokens, turns, false, false);
    }

    /**
     * Evaluate a recording-rule ratio for every source evaluation bucket.
     *
     * <p>The old fallback selected one "last positive" point. That was enough
     * for a summary card, but it silently collapsed a range query to one point,
     * leaving the dashboard sparkline with no visible segment. Derivation now
     * aligns the two source series by timestamp and emits an honest point for
     * each bucket for which the denominator is present.</p>
     */
    private MetricQueryResult ratioSeries(
            MetricQuery target,
            MetricQueryResult numerator,
            MetricQueryResult denominator,
            boolean numeratorUsesCount,
            boolean zeroIfNumeratorAbsent) {
        return ratioSeries(target, numerator, denominator, numeratorUsesCount, zeroIfNumeratorAbsent, null);
    }

    private MetricQueryResult ratioSeries(
            MetricQuery target, MetricQueryResult numerator, MetricQueryResult denominator,
            boolean numeratorUsesCount, boolean zeroIfNumeratorAbsent,
            List<MetricQueryResult> zeroWitnesses) {
        if (!isUsable(denominator)) {
            return MetricQueryResult.noData(target, sourceName(numerator, denominator));
        }

        TreeSet<Instant> timestamps = new TreeSet<>();
        denominator.points().stream()
                .map(MetricPoint::timestamp)
                .filter(java.util.Objects::nonNull)
                .forEach(timestamps::add);
        if (isUsable(numerator)) {
            numerator.points().stream()
                    .map(MetricPoint::timestamp)
                    .filter(java.util.Objects::nonNull)
                    .forEach(timestamps::add);
        }

        List<MetricPoint> derivedPoints = new ArrayList<>();
        List<MetricQueryResult> usedWitnesses = new ArrayList<>();
        for (Instant timestamp : timestamps) {
            Double denominatorValue = valueAt(denominator, timestamp, false);
            if (!finite(denominatorValue) || denominatorValue <= 0.0) {
                continue;
            }
            Double numeratorValue = valueAt(numerator, timestamp, numeratorUsesCount);
            if (!finite(numeratorValue)) {
                if (!zeroIfNumeratorAbsent) {
                    continue;
                }
                if (zeroWitnesses != null) {
                    MetricQueryResult witness = zeroWitnesses.stream().filter(result -> {
                        Double count = valueAt(result, timestamp, true);
                        return finite(count) && count > 0.0;
                    }).findFirst().orElse(null);
                    if (witness == null) {
                        continue;
                    }
                    if (!usedWitnesses.contains(witness)) usedWitnesses.add(witness);
                }
                numeratorValue = 0.0;
            }
            var derived = evaluator.ratio(numeratorValue, denominatorValue, 0);
            if (derived.isEmpty()) {
                continue;
            }
            double ratio = derived.getAsDouble();
            if (BOUNDED_RATIO_METRICS.contains(target.metricId())
                    && (ratio < 0.0 || ratio > 1.0 || !Double.isFinite(ratio))) {
                // A completed/error count cannot exceed the corresponding
                // started/request population. Returning NO_DATA keeps an
                // invalid source visible as a data-quality problem instead
                // of turning it into a plausible-looking 133% card.
                return MetricQueryResult.noData(
                        target, sourceName(numerator, denominator) + ":invalid-ratio");
            }
            derivedPoints.add(new MetricPoint(
                    timestamp, ratio, denominatorValue,
                    null, null, null, null, Map.of()));
        }
        if (derivedPoints.isEmpty()) {
            return MetricQueryResult.noData(target, sourceName(numerator, denominator));
        }
        return derivedResult(target, derivedPoints, numerator, denominator,
                usedWitnesses.toArray(MetricQueryResult[]::new));
    }

    private MetricQueryResult sumRequired(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources,
            String leftId,
            String rightId) {
        Map<String,String> tokenTags = "RUN-014".equals(target.metricId()) ? target.tags() : Map.of();
        MetricQueryResult left = sources.apply(sourceQuery(target, leftId, tokenTags));
        MetricQueryResult right = sources.apply(sourceQuery(target, rightId, tokenTags));
        if (!isUsable(left) || !isUsable(right)) {
            return MetricQueryResult.noData(target, sourceName(left, right));
        }

        TreeSet<Instant> timestamps = new TreeSet<>();
        left.points().stream()
                .map(MetricPoint::timestamp)
                .filter(java.util.Objects::nonNull)
                .forEach(timestamps::add);
        right.points().stream()
                .map(MetricPoint::timestamp)
                .filter(java.util.Objects::nonNull)
                .forEach(timestamps::add);
        List<MetricPoint> sums = new ArrayList<>();
        boolean safeTokens = "RUN-014".equals(target.metricId()) && target.hasResolvedSystemScope()
                && target.readableSystemKeys().contains("mobile-bank-jiuwen-java");
        for (Instant timestamp : timestamps) {
            Double leftValue, rightValue;
            try {
                leftValue = safeTokens ? safeTokenValueAt(left, timestamp) : valueAt(left, timestamp, false);
                rightValue = safeTokens ? safeTokenValueAt(right, timestamp) : valueAt(right, timestamp, false);
            } catch (TokenSafeIntegerRangeExceeded unsupported) {
                return MetricQueryResult.noData(target, "derived-token-safe-integer-range");
            }
            if (!finite(leftValue) || !finite(rightValue)) {
                continue;
            }
            if (safeTokens && leftValue.longValue() > 9_007_199_254_740_991L - rightValue.longValue())
                return MetricQueryResult.noData(target, "derived-token-safe-integer-range");
            double sum = leftValue + rightValue;
            sums.add(new MetricPoint(timestamp, sum, null, sum, null, null, null,
                    "RUN-014".equals(target.metricId()) ? target.tags() : Map.of()));
        }
        if (sums.isEmpty()) {
            return MetricQueryResult.noData(target, sourceName(left, right));
        }
        return derivedResult(target, sums, left, right);
    }

    private MetricQuery sourceQuery(MetricQuery target, String metricId, Map<String, String> tags) {
        return sourceQuery(target, metricId, tags, target.window(), target.from());
    }

    private MetricQuery sourceQuery(
            MetricQuery target,
            String metricId,
            Map<String, String> tags,
            String window,
            Instant from) {
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(metricId);
        return new MetricQuery(
                descriptor.canonicalMetricId(), descriptor.canonicalName(),
                from, target.to(), window, tags).inheritSystemScopeFrom(target);
    }

    private MetricQuery rawSourceQuery(MetricQuery target, String rawMetricId) {
        return new MetricQuery(
                rawMetricId, LlmLifecycleProjection.canonicalNameFor(rawMetricId),
                target.from(), target.to(), target.window(), target.tags())
                .inheritSystemScopeFrom(target);
    }

    private static boolean isUsable(MetricQueryResult result) {
        return result != null
                && (result.status() == MetricDataStatus.FRESH || result.status() == MetricDataStatus.STALE)
                && result.points() != null
                && !result.points().isEmpty();
    }

    private static boolean finite(Double value) {
        return value != null && Double.isFinite(value);
    }

    private static boolean hasPositiveValue(MetricQueryResult result) {
        if (!isUsable(result)) {
            return false;
        }
        return result.points().stream()
                .map(MetricPoint::value)
                .anyMatch(value -> finite(value) && value > 0.0);
    }

    private static final class TokenSafeIntegerRangeExceeded extends RuntimeException { }
    private static Double safeTokenValueAt(MetricQueryResult result, Instant timestamp) {
        long total = 0L; boolean found = false;
        for (MetricPoint point : result.points()) {
            if (!timestamp.equals(point.timestamp())) continue;
            Double value = point.value();
            if (value == null || !Double.isFinite(value) || value < 0d || value > 9_007_199_254_740_991d
                    || Math.rint(value) != value || total > 9_007_199_254_740_991L - value.longValue())
                throw new TokenSafeIntegerRangeExceeded();
            total += value.longValue(); found = true;
        }
        return found ? (double) total : null;
    }

    private static Double valueAt(
            MetricQueryResult result,
            Instant timestamp,
            boolean useCount) {
        if (!isUsable(result) || timestamp == null) {
            return null;
        }
        double total = 0.0;
        boolean found = false;
        for (MetricPoint point : result.points()) {
            if (!timestamp.equals(point.timestamp())) {
                continue;
            }
            Double value = useCount ? point.count() : point.value();
            if (finite(value)) {
                total += value;
                found = true;
            }
        }
        return found && Double.isFinite(total) ? total : null;
    }

    private static MetricQueryResult derivedResult(
            MetricQuery target,
            List<MetricPoint> points,
            MetricQueryResult left,
            MetricQueryResult right, MetricQueryResult... additionalSources) {
        points.sort(Comparator.comparing(MetricPoint::timestamp));
        List<MetricQueryResult> evidence = new ArrayList<>();
        if (left != null) evidence.add(left);
        if (right != null) evidence.add(right);
        for (MetricQueryResult result : additionalSources) if (result != null) evidence.add(result);
        Instant updatedAt = evidence.stream()
                .filter(java.util.Objects::nonNull)
                .map(MetricQueryResult::sourceUpdatedAt)
                .filter(java.util.Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElseGet(() -> points.get(points.size() - 1).timestamp());
        long freshness = evidence.stream()
                .filter(java.util.Objects::nonNull)
                .mapToLong(MetricQueryResult::freshnessSeconds)
                .max().orElse(-1L);
        return new MetricQueryResult(
                target.metricId(), target.canonicalName(), target.window(),
                points, evidence.stream().anyMatch(result -> result.status() == MetricDataStatus.STALE)
                        ? MetricDataStatus.STALE : MetricDataStatus.FRESH, updatedAt, freshness,
                sourceName(left, right));
    }

    private static String sourceName(MetricQueryResult left, MetricQueryResult right) {
        if ((left != null && isRawSource(left.metricId()))
                || (right != null && isRawSource(right.metricId()))) {
            return "sql-derived:private-raw";
        }
        String leftId = left == null ? "?" : left.metricId();
        String rightId = right == null ? "?" : right.metricId();
        return "sql-derived:" + leftId + "," + rightId;
    }

    private static Duration parseWindow(String window) {
        if (window == null || !window.matches("[1-9][0-9]*[smhd]")) {
            throw new IllegalArgumentException("Invalid metric window");
        }
        long magnitude = Long.parseLong(window.substring(0, window.length() - 1));
        return switch (window.charAt(window.length() - 1)) {
            case 's' -> Duration.ofSeconds(magnitude);
            case 'm' -> Duration.ofMinutes(magnitude);
            case 'h' -> Duration.ofHours(magnitude);
            case 'd' -> Duration.ofDays(magnitude);
            default -> throw new IllegalArgumentException("Invalid metric window");
        };
    }

    private static List<Instant> evaluationTimes(Instant from, Instant to, Duration step) {
        List<Instant> result = new ArrayList<>();
        Instant cursor = from;
        while (!cursor.isAfter(to)) {
            result.add(cursor);
            cursor = cursor.plus(step);
        }
        return result;
    }

    /**
     * Bind a shared GenAI histogram name to a catalog duration id.
     * Request-error counters and peak-TPS ids are not durations and stay unbound.
     */
    public static String externalHistogramCatalogId(String metricName) {
        if (metricName == null || metricName.isBlank()) {
            return null;
        }
        String folded = metricName.toLowerCase(Locale.ROOT).replace('.', '_').replace('-', '_');
        if (folded.contains("time_to_first_chunk") || folded.contains("time_to_first_token")) {
            return "RUN-004";
        }
        if (folded.contains("gen_ai_client_operation_duration")) {
            return "RUN-005";
        }
        return null;
    }

    /**
     * Seconds become milliseconds once. A value already in milliseconds is not scaled again,
     * so 1.2s is 1200ms and never 1.2 or 1_200_000.
     */
    public static double toCatalogMillis(double value, String sourceUnit) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("histogram value must be finite");
        }
        String unit = sourceUnit == null ? "" : sourceUnit.trim().toLowerCase(Locale.ROOT);
        return switch (unit) {
            case "s", "sec", "second", "seconds" -> value * 1_000.0;
            case "ms", "millisecond", "milliseconds" -> value;
            default -> throw new IllegalArgumentException("histogram unit is not seconds or milliseconds");
        };
    }
}
