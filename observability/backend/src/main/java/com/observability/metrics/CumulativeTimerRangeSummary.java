package com.observability.metrics;

import com.observability.model.MetricFact;
import java.time.*;
import java.util.*;

/** No interpolation: only known starts inside the range or a real exact-left baseline qualify. */
final class CumulativeTimerRangeSummary {
    private static final double MAX_SAFE_INTEGER = 9007199254740991d;
    private CumulativeTimerRangeSummary() { }

    static MetricRangeSummary evaluate(MetricQuery query, List<MetricFact> facts,
            Clock clock, Duration freshnessThreshold, boolean enabled) {
        if (!enabled) return empty(query, "NOT_ENABLED", "NOT_ENABLED");
        if (query.systemKey() == null || query.readableSystemKeys().size() != 1)
            return empty(query, "UNAVAILABLE", "SINGLE_SYSTEM_REQUIRED");
        if (!query.from().isBefore(query.to())) return empty(query, "UNAVAILABLE", "INVALID_RANGE");
        Map<String, List<MetricFact>> series = new LinkedHashMap<>();
        for (MetricFact fact : facts) {
            if (fact.getWindowEnd() == null) return invalid(query);
            if (fact.getWindowEnd().isBefore(query.from()) || fact.getWindowEnd().isAfter(query.to())) continue;
            var proof = MetricRangeSourceMetadata.read(fact.getTagsJson());
            if (proof == null || !"ms".equals(proof.unit()))
                return empty(query, "UNAVAILABLE", "UNIT_NOT_VERIFIED");
            if (!proof.sourceStartVerified())
                return empty(query, "UNAVAILABLE", "UNKNOWN_PREFIX");
            if (fact.getSourceSeriesKey() == null || !fact.getSourceSeriesKey().matches("[0-9a-f]{64}"))
                return empty(query, "UNAVAILABLE", "SOURCE_IDENTITY_MISSING");
            if (!query.systemKey().equals(fact.getSystemKey()) || fact.getInstrument() != MetricInstrument.TIMER
                    || fact.getTemporality() != MetricAggregationTemporality.CUMULATIVE
                    || fact.getWindowStart() == null || fact.getWindowStart().isAfter(fact.getWindowEnd())
                    || fact.getObservedAt() == null || !validNumbers(fact)
                    || (fact.getStatus() != MetricDataStatus.FRESH && fact.getStatus() != MetricDataStatus.STALE))
                return invalid(query);
            series.computeIfAbsent(fact.getSourceSeriesKey(), ignored -> new ArrayList<>()).add(fact);
        }
        if (series.isEmpty()) return empty(query, "NO_DATA", "NO_RECEIVED_INTERVALS");
        double count = 0, sum = 0;
        Instant updated = null;
        boolean stale = false, received = false;
        for (List<MetricFact> rows : series.values()) {
            rows.sort(Comparator.comparing(MetricFact::getWindowEnd).thenComparing(MetricFact::getObservedAt));
            MetricFact first = rows.get(0), previous = null;
            if (first.getWindowStart().isBefore(query.from()) && !first.getWindowEnd().equals(query.from()))
                return empty(query, "UNAVAILABLE", "LEFT_BASELINE_MISSING");
            for (MetricFact row : rows) {
                // The key cannot silently change generation, dimensions or physical contract.
                if (!row.getWindowStart().equals(first.getWindowStart())
                        || !MetricRangeSourceMetadata.publicTags(row.getTagsJson()).equals(MetricRangeSourceMetadata.publicTags(first.getTagsJson()))
                        || !Objects.equals(row.getSource(), first.getSource())
                        || !Objects.equals(row.getCanonicalName(), first.getCanonicalName()))
                    return empty(query, "UNAVAILABLE", "SOURCE_CONFLICT");
                if (row.getWindowStart().equals(row.getWindowEnd()) && row.getSampleCount() > 0)
                    return empty(query, "UNAVAILABLE", "UNKNOWN_PREFIX");
                if (previous != null) {
                    if (row.getSampleCount() < previous.getSampleCount() || row.getSampleSum() < previous.getSampleSum()
                            || (row.getWindowEnd().equals(previous.getWindowEnd())
                                && (!row.getSampleCount().equals(previous.getSampleCount())
                                    || !row.getSampleSum().equals(previous.getSampleSum())))
                            || (row.getSampleCount().equals(previous.getSampleCount())
                                && !row.getSampleSum().equals(previous.getSampleSum())))
                        return empty(query, "UNAVAILABLE", "SOURCE_CONFLICT");
                }
                if (row.getWindowEnd().isAfter(query.from())) {
                    received = true;
                    if (updated == null || row.getObservedAt().isAfter(updated)) updated = row.getObservedAt();
                    stale |= row.getStatus() == MetricDataStatus.STALE;
                }
                previous = row;
            }
            MetricFact last = rows.get(rows.size() - 1);
            if (!last.getWindowEnd().isAfter(query.from())) continue;
            boolean baseline = first.getWindowEnd().equals(query.from());
            count += last.getSampleCount() - (baseline ? first.getSampleCount() : 0);
            sum += last.getSampleSum() - (baseline ? first.getSampleSum() : 0);
            if (!Double.isFinite(sum) || !Double.isFinite(count) || count > MAX_SAFE_INTEGER) return invalid(query);
        }
        if (!received) return empty(query, "NO_DATA", "NO_RECEIVED_INTERVALS");
        long age = Math.max(0, Duration.between(updated, clock.instant()).toSeconds());
        MetricDataStatus status = stale || age > freshnessThreshold.toSeconds() ? MetricDataStatus.STALE : MetricDataStatus.FRESH;
        if (count == 0 && sum != 0) return invalid(query);
        return new MetricRangeSummary(1, count > 0 ? "AVAILABLE" : "NO_DATA", count > 0 ? "RECEIVED_INTERVALS" : "ZERO_SAMPLES",
                query.from(), query.to(), query.systemKey(), count > 0 ? sum / count : null, count, sum,
                updated, age, status, "sql-range-summary-v1", "ms", "RANGE_MEAN_OVER_RECEIVED_SAMPLES", false, "整范围可复算样本数");
    }
    private static boolean validNumbers(MetricFact fact) {
        Double count = fact.getSampleCount(), sum = fact.getSampleSum();
        return count != null && Double.isFinite(count) && count >= 0 && count <= MAX_SAFE_INTEGER
                && count == Math.rint(count) && sum != null && Double.isFinite(sum) && sum >= 0
                && (count != 0 || sum == 0);
    }
    private static MetricRangeSummary invalid(MetricQuery q) { return empty(q, "UNAVAILABLE", "INVALID_SOURCE_DATA"); }
    private static MetricRangeSummary empty(MetricQuery q, String state, String reason) { return MetricRangeSummary.empty(q, state, reason); }
}
