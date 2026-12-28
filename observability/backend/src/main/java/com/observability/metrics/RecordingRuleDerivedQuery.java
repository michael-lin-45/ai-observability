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
            "AGT-002", "AGT-018", "AGT-019",
            "REL-001", "REL-003", "REL-005", "REL-006", "REL-018",
            "BUS-019", "QLT-024", "RUN-014", "RUN-024");

    /** Ratio metrics whose canonical unit is a fraction displayed as a percent. */
    private static final Set<String> BOUNDED_RATIO_METRICS = Set.of(
            "AGT-002", "AGT-018", "AGT-019",
            "REL-003", "REL-005", "REL-006", "REL-018",
            "BUS-019", "QLT-024");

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
        return RAW_LLM_CALL_STARTED.equals(metricId)
                || RAW_LLM_CALL_FAILED.equals(metricId)
                || Wave5RawLifecycleProjection.isInternalMetricId(metricId);
    }

    /**
     * Evaluate per-system points without collapsing across systems, so {@link CrossSystemMetricAggregator}
     * can verify system scope, detect heterogeneous contracts, enforce DECISION gates, and compute
     * governed cross-system aggregates + {@code perSystemValues}.
     */
    public MetricQueryResult evaluatePerSystem(
            MetricQuery query,
            Function<MetricQuery, MetricQueryResult> sources) {
        if (query == null || !supports(query.metricId()) || sources == null || catalog == null) {
            return MetricQueryResult.noData(query, "sql-derived");
        }
        if (query.hasResolvedSystemScope() && query.systemKey() == null && query.readableSystemKeys().size() > 1) {
            // REL-001 peak TPS MUST align 1-minute rates across systems BEFORE taking max (R4).
            if ("REL-001".equals(query.metricId())) {
                return rel001PerSystemAlignedRates(query, sources);
            }
            return ScopedMetricQueryResults.queryEachSystem(query, scoped -> evaluate(scoped, sources));
        }
        return evaluate(query, sources);
    }

    public MetricQueryResult evaluate(
            MetricQuery query,
            Function<MetricQuery, MetricQueryResult> sources) {
        if (query == null || !supports(query.metricId()) || sources == null || catalog == null) {
            return MetricQueryResult.noData(query, "sql-derived");
        }
        if(query.hasResolvedSystemScope() && query.systemKey()==null) {
            // Peak TPS is the peak of the combined per-minute counts, not the max of each system's own peak.
            if ("REL-001".equals(query.metricId())) {
                return rel001(query, sources);
            }
            return collapseAuthorizedSystems(query,
                    ScopedMetricQueryResults.queryEachSystem(query, scoped -> evaluate(scoped, sources)));
        }
        return switch (query.metricId()) {
            case "AGT-002" -> ratioCountOverValue(
                    query, sources, "RUN-002", Map.of("result", "completed"), "AGT-001", true);
            case "AGT-018" -> agt018(query, sources);
            case "AGT-019" -> agt019(query, sources);
            case "REL-005" -> ratioCountOverValue(
                    query, sources, "RUN-002", Map.of("result", "error"), "REL-016", true);
            case "REL-001" -> rel001(query, sources);
            case "REL-003" -> rel003Or006(query, sources, true);
            case "REL-006" -> rel003Or006(query, sources, false);
            case "REL-018" -> rel018(query, sources);
            case "BUS-019" -> bus019(query, sources);
            case "QLT-024" -> qlt024(query, sources);
            case "RUN-014" -> sumRequired(query, sources, "RUN-011", "RUN-012");
            case "RUN-024" -> run024(query, sources);
            default -> MetricQueryResult.noData(query, "sql-derived");
        };
    }

    /**
     * Multi-system REL-001 evaluation (R4): fetches 1-minute REL-016 counts per authorized system
     * and emits each system's 1-minute TPS points (count / 60.0) aligned to exact minute timestamps
     * inside the queried range, without collapsing per-system peaks and without zero-filling missing minutes.
     */
    private MetricQueryResult rel001PerSystemAlignedRates(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        List<MetricPoint> allRatePoints = new ArrayList<>();
        Map<String, MetricDataStatus> sourceStates = new LinkedHashMap<>();
        Instant latestUpdated = null;
        long maxFreshness = -1L;
        boolean anyUnavailable = false;
        boolean anyStale = false;
        boolean exactPointQuery = target.from() != null && target.from().equals(target.to());

        for (String systemKey : target.readableSystemKeys()) {
            MetricQuery scopedTarget = target.withSystemKey(systemKey).withGrantedSystemKeys(List.of(systemKey));
            MetricQuery sourceQuery = sourceQuery(
                    scopedTarget, "REL-016", scopedTarget.tags(), "1m", scopedTarget.from());
            MetricQueryResult requests = sources.apply(sourceQuery);
            MetricDataStatus sysStatus = requests == null ? MetricDataStatus.NO_DATA : requests.status();
            sourceStates.put(systemKey, sysStatus);
            if (sysStatus == MetricDataStatus.UNAVAILABLE || sysStatus == MetricDataStatus.NOT_IMPLEMENTED) {
                anyUnavailable = true;
                continue;
            }
            if (sysStatus == MetricDataStatus.STALE) {
                anyStale = true;
            }
            if (!isUsable(requests)) {
                continue;
            }
            if (requests.sourceUpdatedAt() != null
                    && (latestUpdated == null || requests.sourceUpdatedAt().isAfter(latestUpdated))) {
                latestUpdated = requests.sourceUpdatedAt();
            }
            if (requests.freshnessSeconds() > maxFreshness) {
                maxFreshness = requests.freshnessSeconds();
            }

            java.util.NavigableMap<Instant, Double> minuteCounts = new java.util.TreeMap<>();
            for (MetricPoint point : requests.points()) {
                Instant ts = point.timestamp();
                if (ts == null) {
                    continue;
                }
                // Respect cross-window boundaries: only include 1m points within (from, to] (or == to if from==to).
                if (exactPointQuery) {
                    if (!ts.equals(target.to())) {
                        continue;
                    }
                } else {
                    if (target.from() != null && !ts.isAfter(target.from())) {
                        continue;
                    }
                    if (target.to() != null && ts.isAfter(target.to())) {
                        continue;
                    }
                }
                String pointSys = ScopedMetricQueryResults.extractSystemKey(point);
                if (pointSys != null && !systemKey.equals(pointSys)) {
                    continue;
                }
                Double value = finite(point.value())
                        ? point.value()
                        : (finite(point.count()) ? point.count() : null);
                if (finite(value)) {
                    minuteCounts.merge(ts, value, Double::sum);
                }
            }
            if (minuteCounts.isEmpty()) {
                sourceStates.put(systemKey, MetricDataStatus.NO_DATA);
                continue;
            }
            for (Map.Entry<Instant, Double> entry : minuteCounts.entrySet()) {
                double count = entry.getValue();
                allRatePoints.add(new MetricPoint(
                        entry.getKey(), count / 60.0, count, count,
                        null, null, null, Map.of(), systemKey));
            }
        }

        allRatePoints.sort(Comparator.comparing(MetricPoint::timestamp)
                .thenComparing(p -> p.systemKey() == null ? "" : p.systemKey()));
        MetricDataStatus status = anyUnavailable
                ? MetricDataStatus.UNAVAILABLE
                : (allRatePoints.isEmpty()
                        ? MetricDataStatus.NO_DATA
                        : (anyStale ? MetricDataStatus.STALE : MetricDataStatus.FRESH));
        return new MetricQueryResult(
                target.metricId(), target.canonicalName(), target.window(),
                allRatePoints, status, latestUpdated, maxFreshness, "sql-derived:REL-016",
                MetricThresholdStatus.UNKNOWN, sourceStates);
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

        java.util.NavigableMap<Instant, Double> requestCounts = new java.util.TreeMap<>();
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
            for (Double count : requestCounts.subMap(windowStart, false, evaluationTime, true).values()) {
                peakCount = peakCount == null
                        ? count
                        : Math.max(peakCount, count);
            }
            if (finite(peakCount)) {
                peaks.add(new MetricPoint(
                        evaluationTime, peakCount / 60.0, null, null,
                        null, null, null, Map.of(), target.systemKey()));
            }
        }
        if (peaks.isEmpty()) {
            return MetricQueryResult.noData(target, sourceName(requests, requests));
        }
        return derivedResult(target, peaks, requests, requests);
    }

    /** REL-018 uses both persisted counters, with identical cohort filters on both operands. */
    private MetricQueryResult rel018(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        if (!LlmLifecycleProjection.validFilters(target.tags())) {
            return MetricQueryResult.noData(target, "sql-derived:private-raw:unsupported-dimensions");
        }
        Map<String, String> cohortFilters = new LinkedHashMap<>(target.tags());
        cohortFilters.remove(LlmLifecycleProjection.ERROR_TYPE_TAG);
        MetricQueryResult started = sources.apply(rawSourceQuery(target, RAW_LLM_CALL_STARTED, cohortFilters));
        MetricQueryResult failed = sources.apply(rawSourceQuery(target, RAW_LLM_CALL_FAILED));
        if (operandUnavailable(started) || operandUnavailable(failed)) {
            return MetricQueryResult.empty(target, MetricDataStatus.UNAVAILABLE, "sql-derived:private-raw");
        }
        if (!isUsable(started)) return MetricQueryResult.noData(target, "sql-derived:private-raw");
        Set<Instant> incomplete = new java.util.HashSet<>();
        Map<Instant, Map<ModelCallCohort, Double>> starts = lifecycleCounts(started, incomplete);
        Map<Instant, Map<ModelCallCohort, Double>> failures = lifecycleCounts(failed, incomplete);
        List<MetricPoint> points = new ArrayList<>();
        for (var window : starts.entrySet()) {
            Instant timestamp = window.getKey();
            if (incomplete.contains(timestamp)) continue;
            Map<ModelCallCohort, Double> counts = failures.getOrDefault(timestamp, Map.of());
            // A failure overhang from an earlier window or from an uncovered cohort
            // cannot be offset by unrelated starts in a different model or scene.
            if (counts.entrySet().stream().anyMatch(entry -> entry.getValue() > window.getValue()
                    .getOrDefault(entry.getKey(), 0d))) continue;
            double denominator = window.getValue().values().stream().mapToDouble(Double::doubleValue).sum();
            double numerator = counts.values().stream().mapToDouble(Double::doubleValue).sum();
            if (denominator > 0d) {
                points.add(new MetricPoint(timestamp, numerator / denominator, denominator, null,
                        null, null, null, Map.of()));
            }
        }
        return points.isEmpty()
                ? MetricQueryResult.noData(target, incomplete.isEmpty() ? "sql-derived:private-raw"
                        : "sql-derived:private-raw:incomplete-window")
                : derivedResult(target, points, failed, started);
    }

    private static boolean operandUnavailable(MetricQueryResult result) {
        return result == null || result.status() == MetricDataStatus.UNAVAILABLE
                || result.status() == MetricDataStatus.WAITING_SOURCE;
    }

    private record ModelCallCohort(String model, String kind, String scene) {
        static ModelCallCohort from(Map<String, String> tags) {
            return new ModelCallCohort(tags.get(LlmLifecycleProjection.MODEL_TAG),
                    tags.getOrDefault(LlmLifecycleProjection.MODEL_KIND_TAG, LlmLifecycleProjection.UNKNOWN),
                    tags.getOrDefault(LlmLifecycleProjection.INVOCATION_SCENE_TAG, LlmLifecycleProjection.UNKNOWN));
        }
    }

    private static Map<Instant, Map<ModelCallCohort, Double>> lifecycleCounts(
            MetricQueryResult operand, Set<Instant> incomplete) {
        Map<Instant, Map<ModelCallCohort, Double>> counts = new java.util.TreeMap<>();
        if (!isUsable(operand)) return counts;
        for (MetricPoint point : operand.points()) {
            if (point.timestamp() == null) continue;
            if (!finite(point.value()) || point.value() < 0d) {
                incomplete.add(point.timestamp());
                continue;
            }
            counts.computeIfAbsent(point.timestamp(), ignored -> new LinkedHashMap<>())
                    .merge(ModelCallCohort.from(point.tags()), point.value(), Double::sum);
        }
        return counts;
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
        return withContract(
                ratioSeries(target, numerator, denominator, true, zeroIfNumeratorAbsent, zeroWitnesses, true),
                "AGT-002".equals(target.metricId()) ? "run002-completed-over-agt001"
                        : ("REL-003".equals(target.metricId()) || "REL-006".equals(target.metricId())
                                ? "run002-completed-over-rel016" : null));
    }

    private MetricQueryResult agt018(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        Map<String, String> baseTags = new LinkedHashMap<>();
        if (target.tags().containsKey("skill_name")) {
            baseTags.put("skill_name", target.tags().get("skill_name"));
        }
        LinkedHashMap<String, String> successTags = new LinkedHashMap<>(baseTags);
        successTags.put("result", "success");
        MetricQueryResult success = sources.apply(sourceQuery(target, "AGT-016", successTags));
        MetricQueryResult total = sources.apply(
                rawSourceQuery(target, Wave5RawLifecycleProjection.RAW_SKILL_STARTED_ID, baseTags));
        List<MetricQueryResult> witnesses = new ArrayList<>();
        if (isUsable(total)) {
            for (String failureResult : List.of("error", "timeout", "failed", "cancelled")) {
                LinkedHashMap<String, String> failTags = new LinkedHashMap<>(baseTags);
                failTags.put("result", failureResult);
                witnesses.add(sources.apply(sourceQuery(target, "AGT-016", failTags)));
            }
        }
        return ratioSeries(target, success, total, false, true, witnesses, false);
    }

    private MetricQueryResult agt019(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        Map<String, String> skillTag = target.tags().containsKey("skill_name")
                ? Map.of("skill_name", target.tags().get("skill_name"))
                : Map.of();
        MetricQueryResult attempts = sources.apply(
                rawSourceQuery(target, Wave5RawLifecycleProjection.RAW_SKILL_LOAD_ATTEMPT_ID, skillTag));
        if (isUsable(attempts)) {
            return withContract(ratioByPredicate(target, attempts, point -> {
                String res = point.tags().get("result");
                return "parse_error".equals(res) || "schema_error".equals(res)
                        || "not_found".equals(res) || "error".equals(res) || "failed".equals(res);
            }, point -> true), "ai.skill.load.attempt.total");
        }
        MetricQueryResult failed = sources.apply(
                rawSourceQuery(target, Wave5RawLifecycleProjection.RAW_SKILL_LOAD_FAILED_ID, skillTag));
        MetricQueryResult executed = sources.apply(sourceQuery(target, "AGT-016", skillTag));
        if (!isUsable(failed) && !isUsable(executed)) {
            return MetricQueryResult.noData(target, "sql-derived:private-raw");
        }
        TreeSet<Instant> timestamps = new TreeSet<>();
        if (isUsable(failed)) failed.points().stream().map(MetricPoint::timestamp).filter(java.util.Objects::nonNull).forEach(timestamps::add);
        if (isUsable(executed)) executed.points().stream().map(MetricPoint::timestamp).filter(java.util.Objects::nonNull).forEach(timestamps::add);
        List<MetricPoint> points = new ArrayList<>();
        for (Instant ts : timestamps) {
            Double failVal = valueAt(failed, ts, false);
            Double execVal = valueAt(executed, ts, false);
            double f = finite(failVal) ? failVal : 0.0;
            double e = finite(execVal) ? execVal : 0.0;
            double total = f + e;
            if (total <= 0.0) {
                continue;
            }
            var derived = evaluator.ratio(f, total, 0);
            if (derived.isPresent()) {
                points.add(new MetricPoint(ts, derived.getAsDouble(), total, null, null, null, null, Map.of(),
                        target.systemKey(), "skill-load-failed-plus-agt016"));
            }
        }
        return points.isEmpty()
                ? MetricQueryResult.noData(target, "sql-derived:private-raw")
                : derivedResult(target, points, failed, executed);
    }

    private MetricQueryResult rel003Or006(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources,
            boolean preferRel016Denominator) {
        MetricQueryResult outcomes = sources.apply(
                rawSourceQuery(target, Wave5RawLifecycleProjection.RAW_REQUEST_OUTCOME_ID, Map.of()));
        if (isUsable(outcomes)) {
            MetricQueryResult validOutcomes = ratioByPredicate(
                    target,
                    outcomes,
                    point -> "success".equals(point.tags().get("outcome")),
                    point -> Wave5RawLifecycleProjection.ALLOWED_REQUEST_OUTCOMES
                            .contains(point.tags().get("outcome")));
            if (!preferRel016Denominator || !isUsable(validOutcomes)) {
                return withContract(validOutcomes, "ai.request.outcome.total");
            }
            MetricQueryResult rel016 = sources.apply(sourceQuery(target, "REL-016", Map.of()));
            if (!isUsable(rel016)) {
                return withContract(validOutcomes, "ai.request.outcome.total");
            }
            List<MetricPoint> points = new ArrayList<>();
            for (Instant ts : validOutcomes.points().stream().map(MetricPoint::timestamp).toList()) {
                double successCount = 0.0;
                for (MetricPoint p : outcomes.points()) {
                    if (ts.equals(p.timestamp()) && "success".equals(p.tags().get("outcome")) && finite(p.value())) {
                        successCount += p.value();
                    }
                }
                Double denom = valueAt(rel016, ts, false);
                if (!finite(denom) || denom <= 0.0) {
                    denom = valueAt(validOutcomes, ts, true);
                }
                if (finite(denom) && denom > 0.0) {
                    var ratio = evaluator.ratio(successCount, denom, 0);
                    if (ratio.isPresent() && ratio.getAsDouble() <= 1.0) {
                        points.add(new MetricPoint(ts, ratio.getAsDouble(), denom, null, null, null, null, Map.of(),
                                target.systemKey(), "ai.request.outcome.total"));
                    }
                }
            }
            return points.isEmpty()
                    ? withContract(validOutcomes, "ai.request.outcome.total")
                    : derivedResult(target, points, outcomes, rel016);
        }
        return ratioCountOverValue(
                target, sources, "RUN-002", Map.of("result", "completed"), "REL-016", true);
    }

    private MetricQueryResult bus019(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        MetricQueryResult empty = sources.apply(
                rawSourceQuery(target, Wave5RawLifecycleProjection.RAW_BUSINESS_RETRIEVAL_EMPTY_ID, Map.of()));
        MetricQueryResult total = sources.apply(
                rawSourceQuery(target, Wave5RawLifecycleProjection.RAW_BUSINESS_RETRIEVAL_ID, Map.of()));
        if (isUsable(total)) {
            return withContract(ratioSeries(target, empty, total, false, true), "ai.business.retrieval.total");
        }
        MetricQueryResult qlt011 = sources.apply(sourceQuery(target, "QLT-011", Map.of()));
        if (!isUsable(qlt011)) {
            return MetricQueryResult.noData(target, "sql-derived:QLT-011");
        }
        return withContract(new MetricQueryResult(
                target.metricId(), target.canonicalName(), target.window(),
                qlt011.points().stream()
                        .map(p -> p.systemKey() != null || target.systemKey() == null ? p
                                : new MetricPoint(p.timestamp(), p.value(), p.count(), p.sum(),
                                        p.p50(), p.p95(), p.p99(), p.tags(), target.systemKey(), p.sourceContract()))
                        .toList(),
                qlt011.status(), qlt011.sourceUpdatedAt(),
                qlt011.freshnessSeconds(), "sql-derived:QLT-011"), "qlt011-rag-hit-rate-fallback");
    }

    private MetricQueryResult qlt024(
            MetricQuery target,
            Function<MetricQuery, MetricQueryResult> sources) {
        MetricQueryResult routing = sources.apply(
                rawSourceQuery(target, Wave5RawLifecycleProjection.RAW_INTENT_ROUTING_ID, Map.of()));
        return withContract(ratioByPredicate(
                target,
                routing,
                point -> "low".equals(point.tags().get("confidence_bucket"))
                        || "true".equalsIgnoreCase(point.tags().get("ambiguous")),
                point -> true), "ai.intent.routing.total");
    }

    private static MetricQueryResult withContract(MetricQueryResult result, String contract) {
        if (result == null || contract == null || result.points() == null || result.points().isEmpty()) {
            return result;
        }
        List<MetricPoint> tagged = result.points().stream()
                .map(p -> p.sourceContract() == null ? p.withSourceContract(contract) : p)
                .toList();
        return new MetricQueryResult(
                result.metricId(), result.canonicalName(), result.window(), tagged,
                result.status(), result.sourceUpdatedAt(), result.freshnessSeconds(), result.source(),
                result.thresholdStatus(), result.sourceStates(), result.rangeSummary());
    }

    private MetricQueryResult ratioByPredicate(
            MetricQuery target,
            MetricQueryResult raw,
            java.util.function.Predicate<MetricPoint> numeratorMatch,
            java.util.function.Predicate<MetricPoint> denominatorMatch) {
        if (!isUsable(raw)) {
            return MetricQueryResult.noData(target, "sql-derived:private-raw");
        }
        TreeSet<Instant> timestamps = new TreeSet<>();
        raw.points().stream().map(MetricPoint::timestamp).filter(java.util.Objects::nonNull).forEach(timestamps::add);
        List<MetricPoint> points = new ArrayList<>();
        for (Instant ts : timestamps) {
            double num = 0.0;
            double denom = 0.0;
            for (MetricPoint point : raw.points()) {
                if (!ts.equals(point.timestamp()) || !finite(point.value()) || point.value() < 0.0) {
                    continue;
                }
                if (denominatorMatch.test(point)) {
                    denom += point.value();
                    if (numeratorMatch.test(point)) {
                        num += point.value();
                    }
                }
            }
            if (denom <= 0.0) {
                continue;
            }
            var derived = evaluator.ratio(num, denom, 0);
            if (derived.isPresent()) {
                double ratio = derived.getAsDouble();
                if (BOUNDED_RATIO_METRICS.contains(target.metricId())
                        && (ratio < 0.0 || ratio > 1.0 || !Double.isFinite(ratio))) {
                    return MetricQueryResult.noData(target, "sql-derived:private-raw:invalid-ratio");
                }
                points.add(new MetricPoint(ts, ratio, denom, null, null, null, null, Map.of(), target.systemKey()));
            }
        }
        return points.isEmpty()
                ? MetricQueryResult.noData(target, "sql-derived:private-raw")
                : derivedResult(target, points, raw, null);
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
        return ratioSeries(target, numerator, denominator, numeratorUsesCount, zeroIfNumeratorAbsent, null, true);
    }

    private MetricQueryResult ratioSeries(
            MetricQuery target, MetricQueryResult numerator, MetricQueryResult denominator,
            boolean numeratorUsesCount, boolean zeroIfNumeratorAbsent,
            List<MetricQueryResult> zeroWitnesses,
            boolean witnessUsesCount) {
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
                        Double count = valueAt(result, timestamp, witnessUsesCount);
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
                    null, null, null, null, Map.of(), target.systemKey()));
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
                    "RUN-014".equals(target.metricId()) ? target.tags() : Map.of(), target.systemKey()));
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
        return rawSourceQuery(target, rawMetricId, target.tags());
    }

    private MetricQuery rawSourceQuery(MetricQuery target, String rawMetricId, Map<String, String> tags) {
        String canonicalName = LlmLifecycleProjection.canonicalNameFor(rawMetricId);
        if (canonicalName == null) {
            canonicalName = Wave5RawLifecycleProjection.canonicalNameFor(rawMetricId);
        }
        return new MetricQuery(
                rawMetricId, canonicalName,
                target.from(), target.to(), target.window(), tags)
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

    /**
     * One all-systems series. Ratios stay weighted by the denominator each system already carried.
     * Token totals add. A system that returned no points is absent, not a zero that clears the card.
     */
    private static MetricQueryResult collapseAuthorizedSystems(MetricQuery query, MetricQueryResult split) {
        if (split == null || split.points() == null || split.points().isEmpty()) {
            return split;
        }
        // Never collapse unapproved DECISION metrics across multiple systems (Topic 87 §6).
        if (MetricAggregationCatalog.isDecisionLocked(query.metricId())
                && ScopedMetricQueryResults.reportingSystems(split.points()).size() > 1) {
            return split;
        }
        // Check authoritative sourceContract equality across systems BEFORE collapsing (C14).
        String baselineContract = null;
        for (MetricPoint point : split.points()) {
            String contract = point.resolvedSourceContract();
            if (contract != null) {
                if (baselineContract == null) {
                    baselineContract = contract;
                } else if (!baselineContract.equals(contract)) {
                    return split;
                }
            }
        }
        boolean ratio = BOUNDED_RATIO_METRICS.contains(query.metricId()) || "RUN-024".equals(query.metricId());
        Map<Instant, List<MetricPoint>> byTime = new LinkedHashMap<>();
        for (MetricPoint point : split.points()) {
            if (point.timestamp() == null || !finite(point.value())) {
                continue;
            }
            byTime.computeIfAbsent(point.timestamp(), ignored -> new ArrayList<>()).add(point);
        }
        List<MetricPoint> collapsed = new ArrayList<>();
        for (Map.Entry<Instant, List<MetricPoint>> entry : byTime.entrySet()) {
            List<MetricPoint> group = entry.getValue();
            if (group.size() == 1) {
                collapsed.add(group.get(0));
                continue;
            }
            if (ratio) {
                double denominator = 0.0;
                double numerator = 0.0;
                boolean weighted = true;
                for (MetricPoint point : group) {
                    if (!finite(point.count()) || point.count() <= 0.0) {
                        weighted = false;
                        break;
                    }
                    denominator += point.count();
                    numerator += point.value() * point.count();
                }
                if (!weighted || denominator <= 0.0) {
                    collapsed.addAll(group);
                    continue;
                }
                collapsed.add(new MetricPoint(
                        entry.getKey(), numerator / denominator, denominator, numerator,
                        null, null, null, Map.of()));
                continue;
            }
            double sum = 0.0;
            for (MetricPoint point : group) {
                sum += point.value();
            }
            collapsed.add(new MetricPoint(entry.getKey(), sum, null, sum, null, null, null, Map.of()));
        }
        if (collapsed.isEmpty()) {
            return split;
        }
        collapsed.sort(Comparator.comparing(MetricPoint::timestamp));
        return new MetricQueryResult(
                split.metricId(), split.canonicalName(), split.window(), collapsed,
                split.status(), split.sourceUpdatedAt(), split.freshnessSeconds(), split.source(),
                split.thresholdStatus(), split.sourceStates(), split.rangeSummary());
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
