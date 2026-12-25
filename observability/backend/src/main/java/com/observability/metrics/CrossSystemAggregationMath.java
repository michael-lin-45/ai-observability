package com.observability.metrics;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Pure mathematical cross-system aggregation engine implementing all 20 operators
 * from Topic 87 Attachment A ({@code S, D, I, U, F, P, R, J, T, N, H, V, M, G, K, E, C, X, L, W})
 * with strict negative-case rejections and zero side effects.
 */
public final class CrossSystemAggregationMath {

    private CrossSystemAggregationMath() {
    }

    public record MathResult(
            boolean valid,
            Double value,
            Map<String, Double> quantilesOrDetails,
            Double perSystemSumHint,
            String rejectionReason) {

        public static MathResult ok(double value) {
            return new MathResult(true, value, Map.of(), null, null);
        }

        public static MathResult ok(double value, Map<String, Double> details) {
            return new MathResult(true, value, Map.copyOf(details), null, null);
        }

        public static MathResult rejected(String reason) {
            return new MathResult(false, null, Map.of(), null, reason);
        }

        public static MathResult rejectedWithHint(String reason, Double perSystemSumHint) {
            return new MathResult(false, null, Map.of(), perSystemSumHint, reason);
        }
    }

    /** S: Unique increment sum with event-ID deduplication per system. */
    public record UniqueFact(String eventId, double amount) { }

    public static MathResult operatorS(Map<String, List<UniqueFact>> bySystem, boolean definitionsCompatible) {
        if (!definitionsCompatible) {
            return MathResult.rejected("INCOMPATIBLE_DEFINITION");
        }
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        double total = 0.0;
        for (Map.Entry<String, List<UniqueFact>> entry : bySystem.entrySet()) {
            Set<String> seen = new LinkedHashSet<>();
            for (UniqueFact fact : entry.getValue()) {
                if (fact == null || fact.eventId() == null || fact.eventId().isBlank()
                        || !Double.isFinite(fact.amount()) || fact.amount() < 0.0) {
                    return MathResult.rejected("INVALID_OPERAND");
                }
                if (seen.add(fact.eventId())) {
                    total += fact.amount();
                }
            }
        }
        return MathResult.ok(total);
    }

    /** D: Business-key deduplication by (ownerDomain, flowId). */
    public record BusinessFlowKey(String ownerDomain, String flowId) { }

    public static MathResult operatorD(Map<String, List<BusinessFlowKey>> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        Set<String> unique = new LinkedHashSet<>();
        for (List<BusinessFlowKey> flows : bySystem.values()) {
            for (BusinessFlowKey key : flows) {
                if (key == null || key.ownerDomain() == null || key.ownerDomain().isBlank()
                        || key.flowId() == null || key.flowId().isBlank()) {
                    return MathResult.rejected("MISSING_OWNER_DOMAIN");
                }
                unique.add(key.ownerDomain().trim() + "::" + key.flowId().trim());
            }
        }
        return MathResult.ok((double) unique.size());
    }

    /** I: Unified incident-ID deduplication across systems. */
    public static MathResult operatorI(Map<String, Set<String>> incidentsBySystem, boolean unifiedIncidentIds) {
        if (!unifiedIncidentIds) {
            return MathResult.rejected("MISSING_UNIFIED_IDENTITY");
        }
        if (incidentsBySystem == null || incidentsBySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        Set<String> union = new LinkedHashSet<>();
        for (Set<String> ids : incidentsBySystem.values()) {
            for (String id : ids) {
                if (id == null || id.isBlank()) {
                    return MathResult.rejected("MISSING_UNIFIED_IDENTITY");
                }
                union.add(id.trim());
            }
        }
        return MathResult.ok((double) union.size());
    }

    /** U: Unified anonymous user set union; refuses unmapped local IDs while providing optional sum hint (C07). */
    public static MathResult operatorU(Map<String, Set<String>> usersBySystem, boolean unifiedIdentityVerified) {
        if (usersBySystem == null || usersBySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        double perSystemSum = 0.0;
        for (Set<String> users : usersBySystem.values()) {
            perSystemSum += users == null ? 0 : users.size();
        }
        if (!unifiedIdentityVerified) {
            return MathResult.rejectedWithHint("MISSING_UNIFIED_IDENTITY", perSystemSum);
        }
        Set<String> union = new LinkedHashSet<>();
        for (Set<String> users : usersBySystem.values()) {
            if (users != null) {
                union.addAll(users);
            }
        }
        return MathResult.ok((double) union.size());
    }

    /** F: Cohort-scoped user set ratio; rejects cross-system A-visit + B-ask stitching (C08). */
    public record UserCohort(Set<String> matchedUsers, Set<String> baseUsers) { }

    public static MathResult operatorF(Map<String, UserCohort> cohortsBySystem, boolean unifiedIdentityVerified) {
        if (!unifiedIdentityVerified) {
            return MathResult.rejected("MISSING_UNIFIED_IDENTITY");
        }
        if (cohortsBySystem == null || cohortsBySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        Set<String> matchedUnion = new LinkedHashSet<>();
        Set<String> baseUnion = new LinkedHashSet<>();
        for (UserCohort cohort : cohortsBySystem.values()) {
            if (cohort == null || cohort.matchedUsers() == null || cohort.baseUsers() == null) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            for (String matched : cohort.matchedUsers()) {
                if (!cohort.baseUsers().contains(matched)) {
                    // A user matched in system B without belonging to system B's base cohort
                    // cannot be stitched from system A's base cohort (C08).
                    return MathResult.rejected("CROSS_SYSTEM_COHORT_STITCHING");
                }
            }
            matchedUnion.addAll(cohort.matchedUsers());
            baseUnion.addAll(cohort.baseUsers());
        }
        if (baseUnion.isEmpty()) {
            return MathResult.rejected("ZERO_DENOMINATOR");
        }
        return MathResult.ok((double) matchedUnion.size() / (double) baseUnion.size(),
                Map.of("numerator", (double) matchedUnion.size(), "denominator", (double) baseUnion.size()));
    }

    /** P: Total unique count divided by unified anonymous user set union. */
    public record CountOverUsers(double count, Set<String> users) { }

    public static MathResult operatorP(Map<String, CountOverUsers> bySystem, boolean unifiedIdentityVerified) {
        if (!unifiedIdentityVerified) {
            return MathResult.rejected("MISSING_UNIFIED_IDENTITY");
        }
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        double totalCount = 0.0;
        Set<String> userUnion = new LinkedHashSet<>();
        for (CountOverUsers item : bySystem.values()) {
            if (item == null || !Double.isFinite(item.count()) || item.count() < 0.0 || item.users() == null) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            totalCount += item.count();
            userUnion.addAll(item.users());
        }
        if (userUnion.isEmpty()) {
            return MathResult.rejected("ZERO_DENOMINATOR");
        }
        return MathResult.ok(totalCount / userUnion.size(),
                Map.of("numerator", totalCount, "denominator", (double) userUnion.size()));
    }

    /** R: Denominator-weighted ratio with strict pairing, zero-denominator guard, and real-zero support (C01-C03). */
    public record RatioOperand(Double numerator, Double denominator) { }

    public static MathResult operatorR(Map<String, RatioOperand> bySystem, boolean boundedZeroToOne) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        double totalNum = 0.0;
        double totalDen = 0.0;
        for (RatioOperand op : bySystem.values()) {
            if (op == null || op.numerator() == null || op.denominator() == null
                    || !Double.isFinite(op.numerator()) || !Double.isFinite(op.denominator())
                    || op.numerator() < 0.0 || op.denominator() < 0.0) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            if (op.denominator() == 0.0 && op.numerator() > 0.0) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            if (boundedZeroToOne && op.numerator() > op.denominator()) {
                return MathResult.rejected("INVALID_BOUNDED_RATIO");
            }
            totalNum += op.numerator();
            totalDen += op.denominator();
        }
        if (totalDen <= 0.0) {
            return MathResult.rejected("ZERO_DENOMINATOR");
        }
        double ratio = totalNum / totalDen;
        if (boundedZeroToOne && (ratio < 0.0 || ratio > 1.0)) {
            return MathResult.rejected("INVALID_BOUNDED_RATIO");
        }
        return MathResult.ok(ratio, Map.of("numerator", totalNum, "denominator", totalDen));
    }

    /** J: Attributed clicks / distinct visible exposures (BUS-008); allows > 1.0 without truncating. */
    public static MathResult operatorJ(Map<String, RatioOperand> bySystem, boolean attributionVerified) {
        if (!attributionVerified) {
            return MathResult.rejected("INCOMPATIBLE_DEFINITION");
        }
        return operatorR(bySystem, false);
    }

    /** T: Paired input + output tokens per system before summing (RUN-014, C11). */
    public record TokenPair(Double inputTokens, Double outputTokens) { }

    public static MathResult operatorT(Map<String, TokenPair> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        double total = 0.0;
        for (TokenPair pair : bySystem.values()) {
            if (pair == null || pair.inputTokens() == null || pair.outputTokens() == null
                    || !Double.isFinite(pair.inputTokens()) || !Double.isFinite(pair.outputTokens())
                    || pair.inputTokens() < 0.0 || pair.outputTokens() < 0.0) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            total += pair.inputTokens() + pair.outputTokens();
        }
        return MathResult.ok(total);
    }

    /** N: Total RUN-014 tokens / total REL-016 accepted turns (RUN-024, C11). */
    public static MathResult operatorN(Map<String, RatioOperand> bySystem, boolean denominatorIsRel016) {
        if (!denominatorIsRel016) {
            return MathResult.rejected("INCOMPATIBLE_DEFINITION");
        }
        return operatorR(bySystem, false);
    }

    /** H (raw samples): weighted mean + ascending ceil(p * n) percentiles (C01, C04). */
    public static MathResult operatorHRawSamples(Map<String, List<Double>> samplesBySystem) {
        if (samplesBySystem == null || samplesBySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        List<Double> all = new ArrayList<>();
        double sum = 0.0;
        for (List<Double> samples : samplesBySystem.values()) {
            if (samples == null) {
                continue;
            }
            for (Double sample : samples) {
                if (sample == null || !Double.isFinite(sample) || sample < 0.0) {
                    return MathResult.rejected("INVALID_OPERAND");
                }
                all.add(sample);
                sum += sample;
            }
        }
        if (all.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        Collections.sort(all);
        double mean = sum / all.size();
        Map<String, Double> details = new LinkedHashMap<>();
        details.put("mean", mean);
        details.put("count", (double) all.size());
        details.put("sum", sum);
        details.put("p50", ceilPercentile(all, 0.50));
        details.put("p90", ceilPercentile(all, 0.90));
        details.put("p95", ceilPercentile(all, 0.95));
        details.put("p99", ceilPercentile(all, 0.99));
        return MathResult.ok(mean, details);
    }

    /** H (histogram buckets): single unit conversion s->ms, identical bounds check, weighted mean + bucket quantiles (C04, C05). */
    public record HistogramInput(
            String unit,
            List<Double> upperBounds,
            List<Long> cumulativeCounts,
            double sum,
            long count) { }

    public static MathResult operatorHHistogram(Map<String, HistogramInput> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        List<Double> canonicalBoundsMs = null;
        long[] mergedCumulative = null;
        double totalSumMs = 0.0;
        long totalCount = 0L;

        for (HistogramInput input : bySystem.values()) {
            if (input == null || input.upperBounds() == null || input.cumulativeCounts() == null
                    || input.upperBounds().isEmpty()
                    || input.upperBounds().size() != input.cumulativeCounts().size()
                    || input.count() <= 0) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            List<Double> boundsMs = new ArrayList<>(input.upperBounds().size());
            for (Double bound : input.upperBounds()) {
                if (bound == null) {
                    return MathResult.rejected("INVALID_OPERAND");
                }
                boundsMs.add(Double.isInfinite(bound)
                        ? Double.POSITIVE_INFINITY
                        : RecordingRuleDerivedQuery.toCatalogMillis(bound, input.unit()));
            }
            if (canonicalBoundsMs == null) {
                canonicalBoundsMs = boundsMs;
                mergedCumulative = new long[boundsMs.size()];
            } else if (!boundsEqual(canonicalBoundsMs, boundsMs)) {
                return MathResult.rejected("INCOMPATIBLE_BUCKETS");
            }
            long prev = 0L;
            for (int i = 0; i < input.cumulativeCounts().size(); i++) {
                long c = input.cumulativeCounts().get(i);
                if (c < prev) {
                    return MathResult.rejected("COUNTER_RESET_UNRESOLVED");
                }
                prev = c;
                mergedCumulative[i] += c;
            }
            totalSumMs += RecordingRuleDerivedQuery.toCatalogMillis(input.sum(), input.unit());
            totalCount += input.count();
        }
        if (totalCount <= 0L || canonicalBoundsMs == null || mergedCumulative == null) {
            return MathResult.rejected("NO_DATA");
        }
        double mean = totalSumMs / totalCount;
        Map<String, Double> details = new LinkedHashMap<>();
        details.put("mean", mean);
        details.put("count", (double) totalCount);
        details.put("sum", totalSumMs);
        details.put("p50", histogramQuantile(canonicalBoundsMs, mergedCumulative, 0.50));
        details.put("p90", histogramQuantile(canonicalBoundsMs, mergedCumulative, 0.90));
        details.put("p95", histogramQuantile(canonicalBoundsMs, mergedCumulative, 0.95));
        details.put("p99", histogramQuantile(canonicalBoundsMs, mergedCumulative, 0.99));
        return MathResult.ok(mean, details);
    }

    /** H (bare quantiles without raw samples or compatible buckets): refuse percentile aggregation (C04). */
    public static MathResult operatorHBareQuantilesRefusal() {
        return MathResult.rejected("MISSING_OPERAND");
    }

    /** V: Score distribution (QLT-013, QLT-028): identical scale & evaluator -> weighted mean & P10. */
    public record ScoreInput(String scaleId, String evaluatorVersion, List<Double> scores) { }

    public static MathResult operatorV(Map<String, ScoreInput> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        String scale = null;
        String evaluator = null;
        List<Double> all = new ArrayList<>();
        double sum = 0.0;
        for (ScoreInput input : bySystem.values()) {
            if (input == null || input.scores() == null || input.scores().isEmpty()) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            if (scale == null) {
                scale = input.scaleId();
                evaluator = input.evaluatorVersion();
            } else if (!java.util.Objects.equals(scale, input.scaleId())
                    || !java.util.Objects.equals(evaluator, input.evaluatorVersion())) {
                return MathResult.rejected("INCOMPATIBLE_DEFINITION");
            }
            for (Double score : input.scores()) {
                if (score == null || !Double.isFinite(score)) {
                    return MathResult.rejected("INVALID_OPERAND");
                }
                all.add(score);
                sum += score;
            }
        }
        Collections.sort(all);
        double mean = sum / all.size();
        double p10 = ceilPercentile(all, 0.10);
        return MathResult.ok(mean, Map.of("mean", mean, "p10", p10, "count", (double) all.size()));
    }

    /** M: Per-turn multimodal token distribution (RUN-021): mean, P50, P90; rejects text-turn contamination. */
    public record MultimodalTurnInput(boolean multimodalOnly, List<Double> perTurnTokens) { }

    public static MathResult operatorM(Map<String, MultimodalTurnInput> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        List<Double> all = new ArrayList<>();
        double sum = 0.0;
        for (MultimodalTurnInput input : bySystem.values()) {
            if (input == null || !input.multimodalOnly()) {
                return MathResult.rejected("INCOMPATIBLE_DEFINITION");
            }
            if (input.perTurnTokens() == null || input.perTurnTokens().isEmpty()) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            for (Double tokens : input.perTurnTokens()) {
                if (tokens == null || !Double.isFinite(tokens) || tokens < 0.0) {
                    return MathResult.rejected("INVALID_OPERAND");
                }
                all.add(tokens);
                sum += tokens;
            }
        }
        Collections.sort(all);
        double mean = sum / all.size();
        return MathResult.ok(mean, Map.of(
                "mean", mean,
                "p50", ceilPercentile(all, 0.50),
                "p90", ceilPercentile(all, 0.90),
                "count", (double) all.size()));
    }

    /** G: Time-aligned active concurrency sum -> max & P95 (RUN-017, C10). Missing timestamp != 0. */
    public static MathResult operatorG(Map<String, Map<Instant, Double>> seriesBySystem) {
        return alignedSeriesPeak(seriesBySystem, null, 1.0);
    }

    /** G with explicit expected timestamp grid: detects shared missing buckets across all systems (R4). */
    public static MathResult operatorG(Map<String, Map<Instant, Double>> seriesBySystem,
                                       java.util.Collection<Instant> expectedTimestamps) {
        return alignedSeriesPeak(seriesBySystem, expectedTimestamps, 1.0);
    }

    /**
     * G with O(N_observed) / O(1)-extra-memory expected 1-minute bucket completeness over (from, to].
     * Works identically across ALL allowed standard ranges (5m, 7d, 7d+1m, 8d, 90d, non-whole-minute starts)
     * without materializing huge expected-timestamp lists, and fails closed above MAX_MINUTE_GRID_RANGE_SECONDS (Round 4 F).
     */
    public static final long MAX_MINUTE_GRID_RANGE_SECONDS = 90L * 86_400L;

    public static MathResult operatorGWithExpectedMinuteRange(Map<String, Map<Instant, Double>> seriesBySystem,
                                                              Instant from,
                                                              Instant to) {
        if (seriesBySystem == null || seriesBySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        if (from == null || to == null) {
            return MathResult.rejected("MISSING_TIME_BUCKET");
        }
        TreeSet<Instant> observedTimestamps = new TreeSet<>();
        for (Map<Instant, Double> series : seriesBySystem.values()) {
            if (series == null || series.isEmpty()) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            observedTimestamps.addAll(series.keySet());
        }
        // 1. Check cross-system alignment on observed timestamps first (single-system gap -> MISSING_OPERAND).
        List<Double> combinedSeries = new ArrayList<>(observedTimestamps.size());
        double max = Double.NEGATIVE_INFINITY;
        for (Instant ts : observedTimestamps) {
            double sum = 0.0;
            for (Map<Instant, Double> series : seriesBySystem.values()) {
                Double v = series.get(ts);
                if (v == null || !Double.isFinite(v) || v < 0.0) {
                    return MathResult.rejected("MISSING_OPERAND");
                }
                sum += v;
            }
            combinedSeries.add(sum);
            if (sum > max) {
                max = sum;
            }
        }
        // 2. Verify complete, pure single-grid 1-minute bucket coverage over (from, to] (Round 4 F + Round 5 J):
        // every observed timestamp must belong to the SAME valid 1-minute grid (no mixed/off-grid timestamps).
        String gridError = validatePureOneMinuteGrid(observedTimestamps, from, to);
        if (gridError != null) {
            return MathResult.rejected(gridError);
        }
        List<Double> sorted = new ArrayList<>(combinedSeries);
        Collections.sort(sorted);
        double p95 = ceilPercentile(sorted, 0.95);
        return MathResult.ok(max, Map.of("max", max, "p95", p95, "points", (double) combinedSeries.size()));
    }

    /**
     * Returns {@code null} iff {@code observedTimestamps} matches ONE exact, complete 1-minute bucket grid
     * over {@code (from, to]} with zero missing buckets and zero extra off-grid timestamps.
     * Completeness sub-step scans sorted timestamps in O(1) auxiliary space.
     */
    private static String validatePureOneMinuteGrid(TreeSet<Instant> observedTimestamps, Instant from, Instant to) {
        if (from.equals(to)) {
            if (!observedTimestamps.contains(to)) {
                return "MISSING_TIME_BUCKET";
            }
            return observedTimestamps.size() == 1 ? null : "INCOMPATIBLE_TIME_GRID";
        }
        if (!to.isAfter(from)) {
            return "MISSING_TIME_BUCKET";
        }
        long spanSeconds = java.time.Duration.between(from, to).getSeconds();
        if (spanSeconds > MAX_MINUTE_GRID_RANGE_SECONDS) {
            // Fail closed beyond maximum governed standard range (90 days).
            return "MISSING_TIME_BUCKET";
        }
        long firstWholeMin = Math.floorDiv(from.getEpochSecond(), 60L) + 1L;
        long lastWholeMin = Math.floorDiv(to.getEpochSecond(), 60L);
        long wholeMinCount = Math.max(0L, lastWholeMin - firstWholeMin + 1L);
        long offsetCount = Math.floorDiv(spanSeconds, 60L);

        if (wholeMinCount == 0L && offsetCount == 0L) {
            return observedTimestamps.isEmpty() ? "MISSING_TIME_BUCKET" : null;
        }
        long minRequired = Math.max(wholeMinCount, offsetCount);
        if (observedTimestamps.size() < minRequired) {
            return "MISSING_TIME_BUCKET";
        }

        // Single linear pass over sorted observedTimestamps: verify whether EVERY timestamp belongs
        // exclusively to the contiguous whole-minute grid [firstWholeMin..lastWholeMin] OR exclusively
        // to the contiguous from-anchored grid [1..offsetCount] (when offsetCount >= wholeMinCount).
        long expectedWhole = firstWholeMin;
        boolean allOnWholeGrid = wholeMinCount > 0L;
        long expectedOffset = 1L;
        boolean allOnOffsetGrid = offsetCount > 0L && offsetCount >= wholeMinCount;

        for (Instant ts : observedTimestamps) {
            if (!ts.isAfter(from) || ts.isAfter(to)) {
                allOnWholeGrid = false;
                allOnOffsetGrid = false;
                continue;
            }
            if (allOnWholeGrid) {
                if (ts.getNano() == 0 && Math.floorMod(ts.getEpochSecond(), 60L) == 0L) {
                    long epochMin = Math.floorDiv(ts.getEpochSecond(), 60L);
                    if (epochMin == expectedWhole) {
                        expectedWhole++;
                    } else {
                        allOnWholeGrid = false;
                    }
                } else {
                    allOnWholeGrid = false;
                }
            }
            if (allOnOffsetGrid) {
                java.time.Duration delta = java.time.Duration.between(from, ts);
                if (delta.getNano() == 0 && delta.getSeconds() > 0L && (delta.getSeconds() % 60L) == 0L) {
                    long idx = delta.getSeconds() / 60L;
                    if (idx == expectedOffset) {
                        expectedOffset++;
                    } else {
                        allOnOffsetGrid = false;
                    }
                } else {
                    allOnOffsetGrid = false;
                }
            }
        }
        boolean wholePureComplete = allOnWholeGrid && expectedWhole > lastWholeMin && observedTimestamps.size() == wholeMinCount;
        boolean offsetPureComplete = allOnOffsetGrid && expectedOffset > offsetCount && observedTimestamps.size() == offsetCount;
        if (wholePureComplete || offsetPureComplete) {
            return null;
        }
        // If every expected grid point was present yet extra off-grid points were mixed in, report INCOMPATIBLE_TIME_GRID.
        if (observedTimestamps.size() > minRequired) {
            return "INCOMPATIBLE_TIME_GRID";
        }
        return "MISSING_TIME_BUCKET";
    }

    /** K: Time-aligned 1m request counts summed and divided by 60 -> peak TPS & P95 (REL-001, C10). */
    public static MathResult operatorK(Map<String, Map<Instant, Double>> oneMinuteCountsBySystem) {
        return alignedSeriesPeak(oneMinuteCountsBySystem, null, 60.0);
    }

    /** K with explicit expected 1m timestamp grid: distinguishes observed zero from shared missing minutes (R4). */
    public static MathResult operatorK(Map<String, Map<Instant, Double>> oneMinuteCountsBySystem,
                                       java.util.Collection<Instant> expectedTimestamps) {
        return alignedSeriesPeak(oneMinuteCountsBySystem, expectedTimestamps, 60.0);
    }

    private static MathResult alignedSeriesPeak(Map<String, Map<Instant, Double>> seriesBySystem,
                                                java.util.Collection<Instant> expectedTimestamps,
                                                double divisor) {
        if (seriesBySystem == null || seriesBySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        TreeSet<Instant> observedTimestamps = new TreeSet<>();
        for (Map<Instant, Double> series : seriesBySystem.values()) {
            if (series == null || series.isEmpty()) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            observedTimestamps.addAll(series.keySet());
        }
        TreeSet<Instant> allTimestamps = new TreeSet<>(observedTimestamps);
        if (expectedTimestamps != null && !expectedTimestamps.isEmpty()) {
            allTimestamps.addAll(expectedTimestamps);
        }
        List<Double> combinedSeries = new ArrayList<>(allTimestamps.size());
        double max = Double.NEGATIVE_INFINITY;
        for (Instant ts : allTimestamps) {
            double sum = 0.0;
            int missingOnThisTs = 0;
            for (Map<Instant, Double> series : seriesBySystem.values()) {
                Double v = series.get(ts);
                if (v == null || !Double.isFinite(v) || v < 0.0) {
                    missingOnThisTs++;
                } else {
                    sum += v;
                }
            }
            if (missingOnThisTs > 0) {
                // Distinguish a shared time-grid gap (absent in ALL systems) from a single-system missing operand;
                // neither may ever be padded as 0 (C10, R4).
                if (missingOnThisTs == seriesBySystem.size()) {
                    return MathResult.rejected("MISSING_TIME_BUCKET");
                }
                return MathResult.rejected("MISSING_OPERAND");
            }
            double combined = sum / divisor;
            combinedSeries.add(combined);
            if (combined > max) {
                max = combined;
            }
        }
        List<Double> sorted = new ArrayList<>(combinedSeries);
        Collections.sort(sorted);
        double p95 = ceilPercentile(sorted, 0.95);
        return MathResult.ok(max, Map.of("max", max, "p95", p95, "points", (double) combinedSeries.size()));
    }

    /** E: Per-query retrieval metric (Precision@K, Recall@K, nDCG@K) weighted by valid query count; rejects differing K. */
    public record RetrievalQueryScores(int k, List<Double> perQueryScores) { }

    public static MathResult operatorE(Map<String, RetrievalQueryScores> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        Integer expectedK = null;
        double sum = 0.0;
        long count = 0L;
        for (RetrievalQueryScores item : bySystem.values()) {
            if (item == null || item.k() <= 0 || item.perQueryScores() == null || item.perQueryScores().isEmpty()) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            if (expectedK == null) {
                expectedK = item.k();
            } else if (!expectedK.equals(item.k())) {
                return MathResult.rejected("INCOMPATIBLE_DEFINITION");
            }
            for (Double s : item.perQueryScores()) {
                if (s == null || !Double.isFinite(s) || s < 0.0 || s > 1.0) {
                    return MathResult.rejected("INVALID_OPERAND");
                }
                sum += s;
                count++;
            }
        }
        if (count == 0L) {
            return MathResult.rejected("ZERO_DENOMINATOR");
        }
        return MathResult.ok(sum / count, Map.of("mean", sum / count, "validQueries", (double) count));
    }

    /** C: Element-wise confusion matrix merge -> accuracy, positive-class precision & recall (QLT-003/025/026). */
    public record ConfusionMatrixInput(List<String> labels, String truthVersion, long[][] matrix) { }

    public static MathResult operatorC(Map<String, ConfusionMatrixInput> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        List<String> expectedLabels = null;
        String expectedTruth = null;
        long[][] merged = null;
        for (ConfusionMatrixInput input : bySystem.values()) {
            if (input == null || input.labels() == null || input.labels().isEmpty() || input.matrix() == null) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            int n = input.labels().size();
            if (input.matrix().length != n) {
                return MathResult.rejected("INVALID_OPERAND");
            }
            if (expectedLabels == null) {
                expectedLabels = input.labels();
                expectedTruth = input.truthVersion();
                merged = new long[n][n];
            } else if (!expectedLabels.equals(input.labels())
                    || !java.util.Objects.equals(expectedTruth, input.truthVersion())) {
                return MathResult.rejected("INCOMPATIBLE_DEFINITION");
            }
            for (int r = 0; r < n; r++) {
                if (input.matrix()[r] == null || input.matrix()[r].length != n) {
                    return MathResult.rejected("INVALID_OPERAND");
                }
                for (int c = 0; c < n; c++) {
                    if (input.matrix()[r][c] < 0L) {
                        return MathResult.rejected("INVALID_OPERAND");
                    }
                    merged[r][c] += input.matrix()[r][c];
                }
            }
        }
        if (merged == null) {
            return MathResult.rejected("NO_DATA");
        }
        long total = 0L;
        long correct = 0L;
        for (int r = 0; r < merged.length; r++) {
            for (int c = 0; c < merged.length; c++) {
                total += merged[r][c];
                if (r == c) {
                    correct += merged[r][c];
                }
            }
        }
        if (total <= 0L) {
            return MathResult.rejected("ZERO_DENOMINATOR");
        }
        double accuracy = (double) correct / total;
        Map<String, Double> details = new LinkedHashMap<>();
        details.put("accuracy", accuracy);
        details.put("total", (double) total);
        details.put("correct", (double) correct);
        // Positive class = index 0 (matches Attachment A / CSV [[8,2],[1,9]] + [[1,0],[1,0]] -> [[9,2],[2,9]] -> P=9/11, R=9/11).
        long tp = merged[0][0];
        long rowSum0 = 0L;
        long colSum0 = 0L;
        for (int i = 0; i < merged.length; i++) {
            rowSum0 += merged[0][i];
            colSum0 += merged[i][0];
        }
        if (colSum0 > 0L) {
            details.put("positivePrecision", (double) tp / colSum0);
        }
        if (rowSum0 > 0L) {
            details.put("positiveRecall", (double) tp / rowSum0);
        }
        return MathResult.ok(accuracy, details);
    }

    /** X: Per-class merge then equal-weight macro average (QLT-014); rejects missing class. */
    public static MathResult operatorX(Map<String, Map<String, RatioOperand>> classCountsBySystem) {
        if (classCountsBySystem == null || classCountsBySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        Set<String> expectedClasses = null;
        Map<String, double[]> merged = new TreeMap<>();
        for (Map<String, RatioOperand> perClass : classCountsBySystem.values()) {
            if (perClass == null || perClass.isEmpty()) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            if (expectedClasses == null) {
                expectedClasses = new TreeSet<>(perClass.keySet());
            } else if (!expectedClasses.equals(perClass.keySet())) {
                return MathResult.rejected("INCOMPATIBLE_DEFINITION");
            }
            for (Map.Entry<String, RatioOperand> entry : perClass.entrySet()) {
                RatioOperand op = entry.getValue();
                if (op == null || op.numerator() == null || op.denominator() == null
                        || op.numerator() < 0.0 || op.denominator() < 0.0 || op.numerator() > op.denominator()) {
                    return MathResult.rejected("INVALID_OPERAND");
                }
                double[] acc = merged.computeIfAbsent(entry.getKey(), ignored -> new double[2]);
                acc[0] += op.numerator();
                acc[1] += op.denominator();
            }
        }
        double macroSum = 0.0;
        Map<String, Double> details = new LinkedHashMap<>();
        for (Map.Entry<String, double[]> entry : merged.entrySet()) {
            double den = entry.getValue()[1];
            if (den <= 0.0) {
                return MathResult.rejected("ZERO_DENOMINATOR");
            }
            double classAcc = entry.getValue()[0] / den;
            details.put("class_" + entry.getKey(), classAcc);
            macroSum += classAcc;
        }
        double macroAvg = macroSum / merged.size();
        details.put("macroAverage", macroAvg);
        return MathResult.ok(macroAvg, details);
    }

    /** L: Service-second weighted availability (REL-007, GOV-011): sum(healthySec) / sum(scheduledSec). */
    public record ServiceAvailabilitySeconds(double healthySeconds, double scheduledSeconds) { }

    public static MathResult operatorL(Map<String, ServiceAvailabilitySeconds> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        double healthy = 0.0;
        double scheduled = 0.0;
        for (ServiceAvailabilitySeconds item : bySystem.values()) {
            if (item == null || !Double.isFinite(item.healthySeconds()) || !Double.isFinite(item.scheduledSeconds())
                    || item.healthySeconds() < 0.0 || item.scheduledSeconds() < 0.0
                    || item.healthySeconds() > item.scheduledSeconds()) {
                return MathResult.rejected("INVALID_OPERAND");
            }
            healthy += item.healthySeconds();
            scheduled += item.scheduledSeconds();
        }
        if (scheduled <= 0.0) {
            return MathResult.rejected("ZERO_DENOMINATOR");
        }
        return MathResult.ok(healthy / scheduled,
                Map.of("healthySeconds", healthy, "scheduledSeconds", scheduled));
    }

    /** W: Threat scenario matrix (GOV-007): scenarios covered by ALL applicable systems / union of applicable scenarios. */
    public record ThreatCoverageInput(String matrixVersion, Set<String> applicableScenarios, Set<String> coveredScenarios) { }

    public static MathResult operatorW(Map<String, ThreatCoverageInput> bySystem) {
        if (bySystem == null || bySystem.isEmpty()) {
            return MathResult.rejected("NO_DATA");
        }
        String expectedVersion = null;
        Set<String> applicableUnion = new LinkedHashSet<>();
        for (ThreatCoverageInput input : bySystem.values()) {
            if (input == null || input.applicableScenarios() == null || input.coveredScenarios() == null) {
                return MathResult.rejected("MISSING_OPERAND");
            }
            if (expectedVersion == null) {
                expectedVersion = input.matrixVersion();
            } else if (!java.util.Objects.equals(expectedVersion, input.matrixVersion())) {
                return MathResult.rejected("INCOMPATIBLE_DEFINITION");
            }
            applicableUnion.addAll(input.applicableScenarios());
        }
        if (applicableUnion.isEmpty()) {
            return MathResult.rejected("ZERO_DENOMINATOR");
        }
        int fullyCovered = 0;
        for (String scenario : applicableUnion) {
            boolean allApplicableCover = true;
            for (ThreatCoverageInput input : bySystem.values()) {
                if (input.applicableScenarios().contains(scenario) && !input.coveredScenarios().contains(scenario)) {
                    allApplicableCover = false;
                    break;
                }
            }
            if (allApplicableCover) {
                fullyCovered++;
            }
        }
        return MathResult.ok((double) fullyCovered / applicableUnion.size(),
                Map.of("coveredScenarios", (double) fullyCovered, "applicableScenarios", (double) applicableUnion.size()));
    }

    /** Ascending 1-indexed ceil(p * n) percentile matching Attachment A & CSV spec. */
    public static double ceilPercentile(List<Double> sortedAscending, double p) {
        int n = sortedAscending.size();
        int idx = Math.max(1, Math.min(n, (int) Math.ceil(p * n))) - 1;
        return sortedAscending.get(idx);
    }

    private static boolean boundsEqual(List<Double> a, List<Double> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            double x = a.get(i);
            double y = b.get(i);
            if (Double.isInfinite(x) && Double.isInfinite(y)) {
                continue;
            }
            if (Math.abs(x - y) > 1e-6) {
                return false;
            }
        }
        return true;
    }

    private static double histogramQuantile(List<Double> bounds, long[] cumulativeCounts, double q) {
        long total = cumulativeCounts[cumulativeCounts.length - 1];
        if (total <= 0L) {
            return Double.NaN;
        }
        double rank = q * total;
        long prevCount = 0L;
        double prevBound = 0.0;
        for (int i = 0; i < bounds.size(); i++) {
            long count = cumulativeCounts[i];
            double upper = bounds.get(i);
            if (count >= rank) {
                if (Double.isInfinite(upper)) {
                    return prevBound;
                }
                long bucketCount = count - prevCount;
                if (bucketCount <= 0L) {
                    return upper;
                }
                double fraction = (rank - prevCount) / bucketCount;
                return prevBound + (upper - prevBound) * fraction;
            }
            prevCount = count;
            if (!Double.isInfinite(upper)) {
                prevBound = upper;
            }
        }
        return prevBound;
    }
}
