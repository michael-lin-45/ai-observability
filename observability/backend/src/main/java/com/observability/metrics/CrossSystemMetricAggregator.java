package com.observability.metrics;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Centralized cross-system metric aggregation service (Topic 87 §6).
 *
 * <p>Enforces the strict constraint priority order:
 * <ol>
 *   <li>Access denied / contaminated system scope -> {@code UNAVAILABLE} / {@code CONTAMINATED_SYSTEM_SCOPE}</li>
 *   <li>{@code WAITING_SOURCE} / {@code WAITING_EXTERNAL} / {@code WAITING_EVALUATION} -> {@code WAITING}</li>
 *   <li>Any target system {@code UNAVAILABLE} or {@code NOT_IMPLEMENTED} -> {@code UNAVAILABLE} / {@code SOURCE_UNAVAILABLE}</li>
 *   <li>Unregistered metric ID or rule drift -> {@code SPLIT_ONLY} / {@code UNREGISTERED_AGGREGATION_RULE}</li>
 *   <li>Heterogeneous {@code sourceContract} across systems -> {@code SPLIT_ONLY} / {@code INCOMPATIBLE_DEFINITION}</li>
 *   <li>Unapproved {@code DECISION} metric -> {@code SPLIT_ONLY} / {@code DECISION_REQUIRED}</li>
 *   <li>{@code IDENTITY} metric without verified unified anonymous identity -> {@code SPLIT_ONLY} / {@code MISSING_UNIFIED_IDENTITY}</li>
 *   <li>Partial coverage -> {@code PARTIAL} (only if allowed by rule and missing reasons are {@code MISSING_SAMPLES}/{@code NO_DATA}/{@code NOT_APPLICABLE}), else {@code SPLIT_ONLY}</li>
 *   <li>Full coverage -> exact operator aggregation ({@code FULL})</li>
 * </ol>
 */
@Component
public class CrossSystemMetricAggregator {

    /**
     * Cumulative selected-period metrics whose 5m snapshots are cumulative from query.from().
     * Their per-system period value MUST be read from the latest timestamp per system,
     * never summed across 5m points (fixes cumulative double-weighting bug).
     */
    public static final Set<String> CUMULATIVE_SELECTED_PERIOD_METRICS = Set.of(
            "USG-001", "USG-006", "USG-008", "USG-011",
            "USG-014", "USG-015", "USG-016", "USG-017",
            "BUS-003", "BUS-008", "BUS-009", "BUS-012",
            "BUS-015", "BUS-017", "BUS-018", "BUS-021",
            "QLT-023", "QLT-027", "QLT-031");

    private static final Set<String> PARTIAL_ALLOWED_MISSING_REASONS = Set.of(
            "MISSING_SAMPLES", "NO_DATA", "NOT_APPLICABLE");

    private static final Set<String> UV_HINT_METRICS = Set.of(
            "USG-001", "USG-008", "USG-011", "BUS-009");

    public MetricQueryResult aggregate(
            MetricQuery query,
            BackendMetricCatalog.MetricDescriptor descriptor,
            MetricQueryResult rawResult) {
        return aggregate(query, descriptor, rawResult, Set.of(), Map.of());
    }

    public MetricQueryResult aggregate(
            MetricQuery query,
            BackendMetricCatalog.MetricDescriptor descriptor,
            MetricQueryResult rawResult,
            Set<String> approvedDecisionMetrics,
            Map<String, String> systemInapplicabilityReasons) {
        if (query == null || rawResult == null) {
            return rawResult;
        }
        String metricId = query.metricId();
        List<String> targetSystems = resolveTargetSystems(query, rawResult);
        Optional<MetricAggregationCatalog.AggregationRule> ruleOpt = MetricAggregationCatalog.find(metricId);
        String method = ruleOpt.map(MetricAggregationCatalog.AggregationRule::aggregationMethod).orElse("UNREGISTERED");

        // Priority 1: Contaminated system scope (B14 / §6)
        if (ScopedMetricQueryResults.CONTAMINATED_SYSTEM_SCOPE_SOURCE.equals(rawResult.source())) {
            Map<String, String> missing = new LinkedHashMap<>();
            for (String sys : targetSystems) {
                missing.put(sys, "CONTAMINATED_SYSTEM_SCOPE");
            }
            return rawResult.withAggregation(
                    "UNAVAILABLE", null, null, List.of(), missing, Map.of(),
                    "CONTAMINATED_SYSTEM_SCOPE", MetricAggregationCatalog.RULE_VERSION, method, null);
        }

        // Priority 2: Catalog or result WAITING_* states (never emit numbers)
        MetricDataStatus waitingStatus = detectWaitingStatus(descriptor, rawResult);
        if (waitingStatus != null) {
            Map<String, String> missing = new LinkedHashMap<>();
            for (String sys : targetSystems) {
                missing.put(sys, waitingStatus.name());
            }
            return rawResult.withAggregation(
                    "WAITING", null, null, List.of(), missing, Map.of(),
                    waitingStatus.name(), MetricAggregationCatalog.RULE_VERSION, method, null);
        }

        // Group points by systemKey and build perSystemValues
        Map<String, List<MetricPoint>> pointsBySystem = groupPointsBySystem(query, rawResult.points());
        Map<String, PerSystemMetricValue> perSystemValues = new LinkedHashMap<>();
        List<String> contributingSystems = new ArrayList<>();
        Map<String, String> missingSystems = new LinkedHashMap<>();

        boolean anyUnavailable = rawResult.status() == MetricDataStatus.UNAVAILABLE
                || rawResult.status() == MetricDataStatus.NOT_IMPLEMENTED;

        for (String system : targetSystems) {
            MetricDataStatus sysStatus = rawResult.sourceStates().getOrDefault(system, rawResult.status());
            if (sysStatus == MetricDataStatus.UNAVAILABLE || sysStatus == MetricDataStatus.NOT_IMPLEMENTED) {
                anyUnavailable = true;
            }
            List<MetricPoint> sysPoints = pointsBySystem.getOrDefault(system, List.of());
            if (!sysPoints.isEmpty() && sysStatus != MetricDataStatus.UNAVAILABLE
                    && sysStatus != MetricDataStatus.NOT_IMPLEMENTED) {
                SystemSummary summary = summarizeSystem(
                        metricId, ruleOpt.orElse(null), sysPoints, sysStatus);
                perSystemValues.put(system, summary.value());
                if (summary.incompleteReason() != null) {
                    missingSystems.put(system, summary.incompleteReason());
                } else if (isFinite(summary.value().value())) {
                    contributingSystems.add(system);
                } else {
                    missingSystems.put(system, resolveMissingReason(system, sysStatus, systemInapplicabilityReasons));
                }
            } else {
                String missingReason = resolveMissingReason(system, sysStatus, systemInapplicabilityReasons);
                missingSystems.put(system, missingReason);
                perSystemValues.put(system, new PerSystemMetricValue(
                        null, sysStatus, null, null, null, null, null, null, null));
            }
        }
        Collections.sort(contributingSystems);

        // Priority 3: Any target system UNAVAILABLE or NOT_IMPLEMENTED -> UNAVAILABLE (C06)
        if (anyUnavailable) {
            return rawResult.withAggregation(
                    "UNAVAILABLE", null, null, contributingSystems, missingSystems, perSystemValues,
                    "SOURCE_UNAVAILABLE", MetricAggregationCatalog.RULE_VERSION, method, null);
        }

        // Priority 4: Unregistered metric ID -> SPLIT_ONLY / UNREGISTERED_AGGREGATION_RULE (C15)
        if (ruleOpt.isEmpty()) {
            return rawResult.withAggregation(
                    "SPLIT_ONLY", null, null, contributingSystems, missingSystems, perSystemValues,
                    "UNREGISTERED_AGGREGATION_RULE", MetricAggregationCatalog.RULE_VERSION, method, null);
        }
        MetricAggregationCatalog.AggregationRule rule = ruleOpt.get();

        // No contributing systems anywhere -> SPLIT_ONLY if incomplete weight/operand, else NO_DATA
        if (contributingSystems.isEmpty()) {
            String reason = primaryMissingReason(missingSystems);
            String coverage = ("MISSING_SAMPLE_WEIGHT".equals(reason) || "MISSING_OPERAND".equals(reason))
                    ? "SPLIT_ONLY"
                    : "NO_DATA";
            return rawResult.withAggregation(
                    coverage, null, null, List.of(), missingSystems, perSystemValues,
                    reason, MetricAggregationCatalog.RULE_VERSION, method, null);
        }

        // Single-system scope: return that system's governed value directly
        if (targetSystems.size() <= 1) {
            String onlySystem = contributingSystems.get(0);
            PerSystemMetricValue single = perSystemValues.get(onlySystem);
            return rawResult.withAggregation(
                    "FULL", single.value(), null, contributingSystems, Map.of(), perSystemValues,
                    null, MetricAggregationCatalog.RULE_VERSION, method, null);
        }

        // ── Multi-system aggregation guardrails (targetSystems.size() > 1) ────

        // Priority 5: Heterogeneous sourceContract across contributing systems (C14)
        if (hasConflictingSourceContracts(contributingSystems, perSystemValues)) {
            return rawResult.withAggregation(
                    "SPLIT_ONLY", null, null, contributingSystems, missingSystems, perSystemValues,
                    "INCOMPATIBLE_DEFINITION", MetricAggregationCatalog.RULE_VERSION, method, null);
        }

        // Priority 6: DECISION gate (unapproved metrics locked to SPLIT_ONLY)
        if (rule.isDecisionLocked(approvedDecisionMetrics)) {
            return rawResult.withAggregation(
                    "SPLIT_ONLY", null, null, contributingSystems, missingSystems, perSystemValues,
                    "DECISION_REQUIRED", MetricAggregationCatalog.RULE_VERSION, method, null);
        }

        // Priority 7: IDENTITY gate without verified unified anonymous identity (C07)
        if (rule.gate() == MetricAggregationCatalog.AggregationGate.IDENTITY) {
            Double sumHint = null;
            if (UV_HINT_METRICS.contains(metricId)) {
                double sum = 0.0;
                for (String sys : contributingSystems) {
                    sum += perSystemValues.get(sys).value();
                }
                sumHint = sum;
            }
            return rawResult.withAggregation(
                    "SPLIT_ONLY", null, null, contributingSystems, missingSystems, perSystemValues,
                    "MISSING_UNIFIED_IDENTITY", MetricAggregationCatalog.RULE_VERSION, method, sumHint);
        }

        // Priority 8: Partial coverage (0 < contributing < target)
        if (contributingSystems.size() < targetSystems.size()) {
            if (missingSystems.containsValue("MISSING_SAMPLE_WEIGHT")) {
                return rawResult.withAggregation(
                        "SPLIT_ONLY", null, null, contributingSystems, missingSystems, perSystemValues,
                        "MISSING_SAMPLE_WEIGHT", MetricAggregationCatalog.RULE_VERSION, method, null);
            }
            if (missingSystems.containsValue("MISSING_OPERAND")) {
                return rawResult.withAggregation(
                        "SPLIT_ONLY", null, null, contributingSystems, missingSystems, perSystemValues,
                        "MISSING_OPERAND", MetricAggregationCatalog.RULE_VERSION, method, null);
            }
            boolean missingReasonsPermitted = !missingSystems.isEmpty()
                    && missingSystems.values().stream().allMatch(PARTIAL_ALLOWED_MISSING_REASONS::contains);
            if (rule.allowPartialSample() && missingReasonsPermitted) {
                AggregationComputation partial = computeAcrossSystems(
                        query, rule, contributingSystems, perSystemValues, pointsBySystem);
                if (partial.valid()) {
                    return rawResult.withAggregation(
                            "PARTIAL", null, partial.value(), contributingSystems, missingSystems, perSystemValues,
                            primaryMissingReason(missingSystems), MetricAggregationCatalog.RULE_VERSION, method, null);
                }
                return rawResult.withAggregation(
                        "SPLIT_ONLY", null, null, contributingSystems, missingSystems, perSystemValues,
                        partial.reason(), MetricAggregationCatalog.RULE_VERSION, method, null);
            }
            return rawResult.withAggregation(
                    "SPLIT_ONLY", null, null, contributingSystems, missingSystems, perSystemValues,
                    "PARTIAL_COVERAGE_DISALLOWED", MetricAggregationCatalog.RULE_VERSION, method, null);
        }

        // Priority 9: Full coverage -> exact operator aggregation
        AggregationComputation full = computeAcrossSystems(
                query, rule, contributingSystems, perSystemValues, pointsBySystem);
        if (!full.valid()) {
            String coverage = "ZERO_DENOMINATOR".equals(full.reason()) ? "NO_DATA" : "SPLIT_ONLY";
            return rawResult.withAggregation(
                    coverage, null, null, contributingSystems, missingSystems, perSystemValues,
                    full.reason(), MetricAggregationCatalog.RULE_VERSION, method, null);
        }
        return rawResult.withAggregation(
                "FULL", full.value(), null, contributingSystems, Map.of(), perSystemValues,
                null, MetricAggregationCatalog.RULE_VERSION, method, null);
    }

    private record AggregationComputation(boolean valid, Double value, String reason) {
        static AggregationComputation ok(double value) {
            return new AggregationComputation(true, value, null);
        }

        static AggregationComputation fail(String reason) {
            return new AggregationComputation(false, null, reason);
        }
    }

    private AggregationComputation computeAcrossSystems(
            MetricQuery query,
            MetricAggregationCatalog.AggregationRule rule,
            List<String> contributingSystems,
            Map<String, PerSystemMetricValue> perSystemValues,
            Map<String, List<MetricPoint>> pointsBySystem) {
        return switch (rule.operator()) {
            case S, D, I, T -> {
                double sum = 0.0;
                for (String sys : contributingSystems) {
                    Double v = perSystemValues.get(sys).value();
                    if (!isFinite(v)) {
                        yield AggregationComputation.fail("MISSING_OPERAND");
                    }
                    sum += v;
                }
                yield AggregationComputation.ok(sum);
            }
            case R, J, N -> {
                double weightedNum = 0.0;
                double totalDen = 0.0;
                for (String sys : contributingSystems) {
                    PerSystemMetricValue pv = perSystemValues.get(sys);
                    if (!isFinite(pv.value()) || !isFinite(pv.count()) || pv.count() <= 0.0) {
                        yield AggregationComputation.fail("MISSING_OPERAND");
                    }
                    weightedNum += pv.value() * pv.count();
                    totalDen += pv.count();
                }
                if (totalDen <= 0.0) {
                    yield AggregationComputation.fail("ZERO_DENOMINATOR");
                }
                yield AggregationComputation.ok(weightedNum / totalDen);
            }
            case H -> {
                double totalSum = 0.0;
                double totalCount = 0.0;
                for (String sys : contributingSystems) {
                    PerSystemMetricValue pv = perSystemValues.get(sys);
                    if (!isFinite(pv.count()) || pv.count() <= 0.0) {
                        // Single-system partial value (e.g. RUN-004 A=180ms single bucket, B missing) can still use value
                        if (contributingSystems.size() == 1 && isFinite(pv.value())) {
                            yield AggregationComputation.ok(pv.value());
                        }
                        yield AggregationComputation.fail("MISSING_SAMPLE_WEIGHT");
                    }
                    double sysSum = isFinite(pv.sum()) ? pv.sum() : pv.value() * pv.count();
                    totalSum += sysSum;
                    totalCount += pv.count();
                }
                if (totalCount <= 0.0) {
                    yield AggregationComputation.fail("ZERO_DENOMINATOR");
                }
                yield AggregationComputation.ok(totalSum / totalCount);
            }
            case G -> {
                Map<String, Map<Instant, Double>> aligned = new LinkedHashMap<>();
                for (String sys : contributingSystems) {
                    Map<Instant, Double> series = new TreeMap<>();
                    for (MetricPoint p : pointsBySystem.getOrDefault(sys, List.of())) {
                        if (p.timestamp() != null && isFinite(p.value())) {
                            series.merge(p.timestamp(), p.value(), Double::sum);
                        }
                    }
                    aligned.put(sys, series);
                }
                CrossSystemAggregationMath.MathResult math = CrossSystemAggregationMath.operatorG(aligned);
                yield math.valid()
                        ? AggregationComputation.ok(math.value())
                        : AggregationComputation.fail(math.rejectionReason());
            }
            case K -> {
                Map<String, Map<Instant, Double>> aligned = new LinkedHashMap<>();
                for (String sys : contributingSystems) {
                    Map<Instant, Double> series = new TreeMap<>();
                    for (MetricPoint p : pointsBySystem.getOrDefault(sys, List.of())) {
                        if (p.timestamp() != null && isFinite(p.value())) {
                            series.merge(p.timestamp(), p.value(), Double::sum);
                        }
                    }
                    aligned.put(sys, series);
                }
                // Build expected 1-minute bucket grid for (query.from(), query.to()] so shared missing
                // minutes across ALL systems are detected as MISSING_TIME_BUCKET rather than FULL (R4).
                List<Instant> expectedGrid = expectedAlignedOneMinuteBuckets(query);
                CrossSystemAggregationMath.MathResult math = CrossSystemAggregationMath.operatorG(aligned, expectedGrid);
                yield math.valid()
                        ? AggregationComputation.ok(math.value())
                        : AggregationComputation.fail(math.rejectionReason());
            }
            default -> AggregationComputation.fail("OPERATOR_REQUIRES_RAW_EVIDENCE");
        };
    }

    private static List<Instant> expectedAlignedOneMinuteBuckets(MetricQuery query) {
        if (query == null || query.from() == null || query.to() == null) {
            return List.of();
        }
        Instant from = query.from();
        Instant to = query.to();
        if (from.equals(to)) {
            return List.of(to);
        }
        if (!to.isAfter(from)) {
            return List.of();
        }
        long spanSeconds = java.time.Duration.between(from, to).getSeconds();
        if (spanSeconds < 60L || spanSeconds > 60L * 10_080L) {
            return List.of();
        }
        List<Instant> grid = new ArrayList<>((int) (spanSeconds / 60L));
        Instant cursor = from.plusSeconds(60L);
        while (!cursor.isAfter(to)) {
            grid.add(cursor);
            cursor = cursor.plusSeconds(60L);
        }
        return grid;
    }

    private record SystemSummary(PerSystemMetricValue value, String incompleteReason) {
        static SystemSummary ok(PerSystemMetricValue value) {
            return new SystemSummary(value, null);
        }

        static SystemSummary incomplete(PerSystemMetricValue value, String reason) {
            return new SystemSummary(value, reason);
        }
    }

    private SystemSummary summarizeSystem(
            String metricId,
            MetricAggregationCatalog.AggregationRule rule,
            List<MetricPoint> sysPoints,
            MetricDataStatus sysStatus) {
        String contract = extractSystemContract(sysPoints);
        if (CUMULATIVE_SELECTED_PERIOD_METRICS.contains(metricId)) {
            Instant latest = sysPoints.stream()
                    .map(MetricPoint::timestamp)
                    .filter(java.util.Objects::nonNull)
                    .max(Comparator.naturalOrder())
                    .orElse(null);
            List<MetricPoint> latestPoints = latest == null
                    ? sysPoints
                    : sysPoints.stream().filter(p -> latest.equals(p.timestamp())).toList();
            return summarizePoints(rule, latestPoints, sysStatus, contract, false);
        }
        return summarizePoints(rule, sysPoints, sysStatus, contract, true);
    }

    private SystemSummary summarizePoints(
            MetricAggregationCatalog.AggregationRule rule,
            List<MetricPoint> points,
            MetricDataStatus status,
            String contract,
            boolean aggregateAcrossBuckets) {
        if (points.isEmpty()) {
            return SystemSummary.ok(new PerSystemMetricValue(null, status, null, null, contract, null, null, null, null));
        }
        MetricAggregationCatalog.AggregationOperator op = rule == null ? null : rule.operator();
        if (op == MetricAggregationCatalog.AggregationOperator.S
                || op == MetricAggregationCatalog.AggregationOperator.D
                || op == MetricAggregationCatalog.AggregationOperator.I
                || op == MetricAggregationCatalog.AggregationOperator.T) {
            double total = 0.0;
            boolean hasValue = false;
            for (MetricPoint p : points) {
                if (isFinite(p.value())) {
                    total += p.value();
                    hasValue = true;
                }
            }
            return SystemSummary.ok(new PerSystemMetricValue(
                    hasValue ? total : null, status, hasValue ? total : null, hasValue ? total : null,
                    contract, null, null, null, null));
        }
        if (op == MetricAggregationCatalog.AggregationOperator.R
                || op == MetricAggregationCatalog.AggregationOperator.J
                || op == MetricAggregationCatalog.AggregationOperator.N) {
            double weightedNum = 0.0;
            double totalDen = 0.0;
            boolean allHaveCount = true;
            int finiteBuckets = 0;
            MetricPoint singlePoint = null;
            for (MetricPoint p : points) {
                if (!isFinite(p.value())) {
                    continue;
                }
                finiteBuckets++;
                singlePoint = p;
                if (isFinite(p.count()) && p.count() > 0.0) {
                    weightedNum += p.value() * p.count();
                    totalDen += p.count();
                } else {
                    allHaveCount = false;
                }
            }
            if (finiteBuckets == 0) {
                return SystemSummary.ok(new PerSystemMetricValue(null, status, null, null, contract, null, null, null, null));
            }
            if (allHaveCount && totalDen > 0.0) {
                return SystemSummary.ok(new PerSystemMetricValue(
                        weightedNum / totalDen, status, totalDen, weightedNum,
                        contract, null, null, null, null));
            }
            if (finiteBuckets == 1) {
                return SystemSummary.ok(new PerSystemMetricValue(
                        singlePoint.value(), status, null, null, contract, null, null, null, null));
            }
            // Multi-bucket ratio with missing denominator: NEVER drop earlier buckets or fall back to latest (R5).
            return SystemSummary.incomplete(
                    new PerSystemMetricValue(null, status, null, null, contract, null, null, null, null),
                    "MISSING_OPERAND");
        }
        if (op == MetricAggregationCatalog.AggregationOperator.H) {
            double totalSum = 0.0;
            double totalCount = 0.0;
            boolean hasWeighted = true;
            int finiteBuckets = 0;
            MetricPoint singlePoint = null;
            for (MetricPoint p : points) {
                if (!isFinite(p.value())) {
                    continue;
                }
                finiteBuckets++;
                singlePoint = p;
                if (isFinite(p.count()) && p.count() > 0.0) {
                    double s = isFinite(p.sum()) ? p.sum() : p.value() * p.count();
                    totalSum += s;
                    totalCount += p.count();
                } else {
                    hasWeighted = false;
                }
            }
            if (finiteBuckets == 0) {
                return SystemSummary.ok(new PerSystemMetricValue(null, status, null, null, contract, null, null, null, null));
            }
            if (hasWeighted && totalCount > 0.0) {
                double val = totalSum / totalCount;
                Double p50 = finiteBuckets == 1 ? singlePoint.p50() : null;
                Double p95 = finiteBuckets == 1 ? singlePoint.p95() : null;
                Double p99 = finiteBuckets == 1 ? singlePoint.p99() : null;
                return SystemSummary.ok(new PerSystemMetricValue(
                        val, status, totalCount, totalSum, contract, p50, null, p95, p99));
            }
            if (finiteBuckets == 1) {
                // Single unweighted bucket: keep per-system value visible, count=null so multi-system rejects weight!
                return SystemSummary.ok(new PerSystemMetricValue(
                        singlePoint.value(), status, null, null, contract,
                        singlePoint.p50(), null, singlePoint.p95(), singlePoint.p99()));
            }
            // Multi-bucket H-class metric with any bucket missing sample weight (R5):
            // NEVER silently drop unweighted buckets or fall back to the latest bucket!
            return SystemSummary.incomplete(
                    new PerSystemMetricValue(null, status, null, null, contract, null, null, null, null),
                    "MISSING_SAMPLE_WEIGHT");
        }
        if (op == MetricAggregationCatalog.AggregationOperator.G
                || op == MetricAggregationCatalog.AggregationOperator.K) {
            Double max = null;
            for (MetricPoint p : points) {
                if (isFinite(p.value())) {
                    max = max == null ? p.value() : Math.max(max, p.value());
                }
            }
            return SystemSummary.ok(new PerSystemMetricValue(max, status, null, null, contract, null, null, null, null));
        }
        // Default (U, F, P, or unregistered): take latest finite point
        MetricPoint latest = points.stream()
                .filter(p -> isFinite(p.value()))
                .max(Comparator.comparing(MetricPoint::timestamp, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(points.get(points.size() - 1));
        return SystemSummary.ok(new PerSystemMetricValue(
                latest.value(), status, latest.count(), latest.sum(),
                contract, latest.p50(), null, latest.p95(), latest.p99()));
    }

    /**
     * Fail-closed contract verification (C14, Round 2 audit):
     * - If ALL contributing systems have blank/null contracts, no contract tag is used -> compatible.
     * - If ALL contributing systems share the exact same non-blank contract -> compatible.
     * - If ANY system specifies a non-blank contract while another specifies a different OR blank/null contract -> CONFLICT!
     */
    private static boolean hasConflictingSourceContracts(
            List<String> contributingSystems,
            Map<String, PerSystemMetricValue> perSystemValues) {
        String baseline = null;
        boolean sawBlank = false;
        for (String sys : contributingSystems) {
            String contract = perSystemValues.get(sys).sourceContract();
            if (contract == null || contract.isBlank()) {
                sawBlank = true;
                continue;
            }
            if (baseline == null) {
                baseline = contract;
            } else if (!baseline.equals(contract)) {
                return true;
            }
        }
        return baseline != null && sawBlank;
    }

    private static String extractSystemContract(List<MetricPoint> points) {
        Set<String> contracts = new LinkedHashSet<>();
        for (MetricPoint p : points) {
            String c = p.resolvedSourceContract();
            if (c != null) {
                contracts.add(c);
            }
        }
        if (contracts.isEmpty()) {
            return null;
        }
        return contracts.size() == 1 ? contracts.iterator().next() : String.join("|", contracts);
    }

    private static MetricDataStatus detectWaitingStatus(
            BackendMetricCatalog.MetricDescriptor descriptor,
            MetricQueryResult rawResult) {
        if (descriptor != null) {
            if (descriptor.status() == BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE) {
                return MetricDataStatus.WAITING_SOURCE;
            }
            if (descriptor.status() == BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL) {
                return MetricDataStatus.WAITING_EXTERNAL;
            }
            if (descriptor.status() == BackendMetricCatalog.ImplementationStatus.WAITING_EVALUATION) {
                return MetricDataStatus.WAITING_EVALUATION;
            }
        }
        if (rawResult.status() == MetricDataStatus.WAITING_SOURCE
                || rawResult.status() == MetricDataStatus.WAITING_EXTERNAL
                || rawResult.status() == MetricDataStatus.WAITING_EVALUATION) {
            return rawResult.status();
        }
        return null;
    }

    private static List<String> resolveTargetSystems(MetricQuery query, MetricQueryResult rawResult) {
        if (query.hasResolvedSystemScope()) {
            return new ArrayList<>(query.readableSystemKeys());
        }
        if (query.systemKey() != null && !query.systemKey().isBlank()) {
            return List.of(query.systemKey());
        }
        Set<String> discovered = new TreeSet<>(rawResult.sourceStates().keySet());
        for (MetricPoint p : rawResult.points()) {
            String sys = ScopedMetricQueryResults.extractSystemKey(p);
            if (sys != null) {
                discovered.add(sys);
            }
        }
        return new ArrayList<>(discovered);
    }

    private static Map<String, List<MetricPoint>> groupPointsBySystem(
            MetricQuery query,
            List<MetricPoint> points) {
        Map<String, List<MetricPoint>> grouped = new LinkedHashMap<>();
        for (MetricPoint p : points) {
            String sys = ScopedMetricQueryResults.extractSystemKey(p);
            if (sys == null && query.systemKey() != null) {
                sys = query.systemKey();
            }
            if (sys != null) {
                grouped.computeIfAbsent(sys, ignored -> new ArrayList<>()).add(p);
            }
        }
        return grouped;
    }

    private static String resolveMissingReason(
            String system,
            MetricDataStatus sysStatus,
            Map<String, String> inapplicabilityReasons) {
        if (sysStatus == MetricDataStatus.UNAVAILABLE || sysStatus == MetricDataStatus.NOT_IMPLEMENTED) {
            return "SOURCE_UNAVAILABLE";
        }
        if (inapplicabilityReasons != null && inapplicabilityReasons.containsKey(system)) {
            return inapplicabilityReasons.get(system);
        }
        if (sysStatus == MetricDataStatus.WAITING_SOURCE
                || sysStatus == MetricDataStatus.WAITING_EXTERNAL
                || sysStatus == MetricDataStatus.WAITING_EVALUATION) {
            return sysStatus.name();
        }
        return "MISSING_SAMPLES";
    }

    private static String primaryMissingReason(Map<String, String> missingSystems) {
        if (missingSystems.isEmpty()) {
            return "NO_DATA";
        }
        if (missingSystems.containsValue("SOURCE_UNAVAILABLE")) {
            return "SOURCE_UNAVAILABLE";
        }
        if (missingSystems.containsValue("MISSING_SAMPLE_WEIGHT")) {
            return "MISSING_SAMPLE_WEIGHT";
        }
        if (missingSystems.containsValue("MISSING_OPERAND")) {
            return "MISSING_OPERAND";
        }
        if (missingSystems.containsValue("UNKNOWN_CAPABILITY")) {
            return "UNKNOWN_CAPABILITY";
        }
        if (missingSystems.containsValue("NOT_APPLICABLE")) {
            return "NOT_APPLICABLE";
        }
        if (missingSystems.containsValue("MISSING_SAMPLES")) {
            return "MISSING_SAMPLES";
        }
        return missingSystems.values().iterator().next();
    }

    private static boolean isFinite(Double value) {
        return value != null && Double.isFinite(value);
    }
}
