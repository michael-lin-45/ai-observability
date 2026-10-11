package com.observability.metrics;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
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

/** SQL/信创 DB adapter; raw OTLP samples are authoritative and windows are materialized on query. */
@Component
public class SqlMetricQueryAdapter implements MetricIngestPort, MetricQueryPort {

    private static final TypeReference<Map<String, String>> TAG_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<Long>> LONG_LIST_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<Double>> DOUBLE_LIST_TYPE = new TypeReference<>() { };

    private final MetricFactRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Duration freshnessThreshold;
    private final BackendMetricCatalog catalog;

    @Autowired
    public SqlMetricQueryAdapter(
            MetricFactRepository repository,
            ObjectMapper objectMapper,
            @Value("${observability.metrics.freshness-threshold:PT10M}") Duration freshnessThreshold,
            BackendMetricCatalog catalog) {
        this(repository, objectMapper, Clock.systemUTC(), freshnessThreshold, catalog);
    }

    SqlMetricQueryAdapter(
            MetricFactRepository repository,
            ObjectMapper objectMapper,
            Clock clock,
            Duration freshnessThreshold) {
        this(repository, objectMapper, clock, freshnessThreshold, new BackendMetricCatalog());
    }

    SqlMetricQueryAdapter(
            MetricFactRepository repository,
            ObjectMapper objectMapper,
            Clock clock,
            Duration freshnessThreshold,
            BackendMetricCatalog catalog) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.freshnessThreshold = freshnessThreshold;
        this.catalog = catalog;
    }

    @Override
    public MetricIngestResult ingest(MetricObservation observation) {
        String systemKey = observation.systemKey();
        if (repository.existsBySystemKeyAndFingerprint(systemKey, observation.fingerprint())) {
            return MetricIngestResult.DUPLICATE;
        }
        MetricFact fact = new MetricFact();
        fact.setSystemKey(systemKey);
        fact.setSourceSeriesKey(observation.sourceSeriesKey());
        fact.setFingerprint(observation.fingerprint());
        fact.setMetricId(observation.metricId());
        fact.setCanonicalName(observation.canonicalName());
        fact.setWindowStart(observation.windowStart());
        fact.setWindowEnd(observation.windowEnd());
        fact.setAggWindow(observation.window());
        fact.setValue(observation.value());
        fact.setSampleCount(observation.count());
        fact.setSampleSum(observation.sum());
        fact.setP50(observation.p50());
        fact.setP95(observation.p95());
        fact.setP99(observation.p99());
        fact.setBucketCountsJson(writeJson(observation.bucketCounts()));
        fact.setExplicitBoundsJson(writeJson(observation.explicitBounds()));
        fact.setTagsJson(writeJson(observation.tags()));
        fact.setInstrument(observation.instrument());
        fact.setTemporality(observation.temporality());
        fact.setSource(observation.source());
        fact.setStatus(observation.status());
        fact.setObservedAt(observation.observedAt());
        fact.setIngestedAt(clock.instant());
        try {
            repository.saveAndFlush(fact);
            return MetricIngestResult.INSERTED;
        } catch (DataIntegrityViolationException duplicateRace) {
            if (repository.existsBySystemKeyAndFingerprint(systemKey, observation.fingerprint())) {
                return MetricIngestResult.DUPLICATE;
            }
            throw duplicateRace;
        }
    }

    @Override
    public MetricQueryResult query(MetricQuery query) {
        List<String> readable=query.readableSystemKeys();
        if(readable.isEmpty()) return MetricQueryResult.empty(query,MetricDataStatus.NO_DATA,"sql-scope-denied");
        if(readable.size()==1) {
            MetricQueryResult result=queryScoped(query);
            return result.withSourceStates(Map.of(readable.get(0),result.status()));
        }
        return ScopedMetricQueryResults.queryEachSystem(query,this::queryScoped);
    }

    private MetricQueryResult queryScoped(MetricQuery query) {
        // Authorization before data: an unresolved grant is refused, and an empty grant short-circuits
        // without touching the database. There is no "no system key means every system" read left.
        List<String> readable = query.readableSystemKeys();
        if (readable.isEmpty()) {
            return MetricQueryResult.empty(query, MetricDataStatus.NO_DATA, "sql-scope-denied");
        }
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(query.metricId());
        MetricDataStatus directoryStatus = descriptor.directoryDataStatus();
        Duration window = parseWindow(query.window());
        if (RagHitRateProjection.DERIVED_METRIC_ID.equals(query.metricId())) {
            return queryRagHitRate(query, readable, directoryStatus, window);
        }
        Instant fetchFrom = query.from().minus(window.multipliedBy(2));
        Set<String> governedNames = catalog.physicalCanonicalNames(query.metricId());
        List<MetricFact> facts = deduplicateFacts(repository
                .findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                        query.metricId(), readable, fetchFrom, query.to())
                .stream()
                .filter(fact -> fact.getSystemKey() != null && readable.contains(fact.getSystemKey()))
                .filter(fact -> governedNames.contains(fact.getCanonicalName()))
                .filter(fact -> matches(readTags(fact.getTagsJson()), query.tags()))
                .toList(), query.canonicalName());
        if (facts.isEmpty()) {
            // Data-first: persisted facts stay readable after a directory downgrade so
            // historical/legacy-name rows remain attributable; the waiting status only
            // describes the absence of facts. MetricsQueryService still short-circuits
            // waiting metrics before any port is called.
            return directoryStatus == null
                    ? noData(query)
                    : MetricQueryResult.empty(query, directoryStatus, "catalog");
        }

        Map<SeriesKey, List<MetricFact>> bySeries = new LinkedHashMap<>();
        for (MetricFact fact : facts) {
            SeriesKey key = new SeriesKey(
                    fact.getSystemKey(),
                    readTags(fact.getTagsJson()), fact.getInstrument(),
                    readDoubleList(fact.getExplicitBoundsJson()));
            bySeries.computeIfAbsent(key, ignored -> new ArrayList<>()).add(fact);
        }

        List<MetricPoint> points = new ArrayList<>();
        List<Instant> evaluationTimes = evaluationTimes(query.from(), query.to(), window);
        Map<SeriesKey, SeriesIndex> indexed = indexSeries(bySeries);
        if (indexed.values().stream().anyMatch(series -> evaluationTimes.stream()
                .anyMatch(time -> mixedCumulativeGenerations(series, time, window)))) {
            return MetricQueryResult.empty(query, MetricDataStatus.UNAVAILABLE, "sql-source-series-cutover");
        }
        for (Map.Entry<SeriesKey, SeriesIndex> entry : indexed.entrySet()) {
            SeriesIndex series = entry.getValue();
            for (Instant evaluationTime : evaluationTimes) {
                MetricPoint point = aggregateAt(entry.getKey(), series, evaluationTime, window);
                if (point != null) {
                    points.add(point);
                }
            }
        }
        if (points.isEmpty()) {
            return noData(query);
        }
        points.sort(Comparator.comparing(MetricPoint::timestamp)
                .thenComparing(point -> canonicalTags(point.tags())));
        points = points.stream()
                // Keep SQL and Prometheus query ports on the same contract:
                // empty timer heartbeats are not data points and cannot produce
                // a curve or make a NO_DATA response look populated.
                .filter(MetricPoint::hasObservation)
                .toList();
        if (points.isEmpty()) {
            return noData(query);
        }
        List<Instant> observingTimes = points.stream()
                .map(MetricPoint::timestamp)
                .toList();
        Instant latestObservedAt = facts.stream()
                .filter(fact -> !fact.getWindowEnd().isAfter(query.to()))
                .filter(fact -> hasObservingWindow(observingTimes, fact.getWindowEnd(), window))
                .map(MetricFact::getObservedAt)
                .max(Comparator.naturalOrder())
                .orElseGet(() -> observingTimes.stream().max(Comparator.naturalOrder()).orElseThrow());
        MetricFact latestFact = facts.stream()
                .filter(fact -> !fact.getWindowEnd().isAfter(query.to()))
                .max(Comparator.comparing(MetricFact::getObservedAt))
                .orElse(null);
        MetricDataStatus latestStatus = latestFact == null
                ? MetricDataStatus.FRESH : latestFact.getStatus();
        long freshness = freshnessSeconds(latestObservedAt);
        Duration allowedFreshness = catalog.freshnessThreshold(
                query.metricId(), freshnessThreshold);
        MetricDataStatus status = latestStatus == MetricDataStatus.FRESH
                && freshness > allowedFreshness.toSeconds()
                ? MetricDataStatus.STALE
                : latestStatus;
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                status, latestObservedAt, freshness, "sql");
    }

    /**
     * Materialize QLT-011 from the raw binary RAG hit samples.  The raw meter
     * is kept outside the 96-item catalog because it is an input signal, not a
     * user-facing metric.  Samples are aggregated per collection first (so
     * cumulative series never subtract against another collection), then
     * combined and inverted to empty-result rate.
     */
    private MetricQueryResult queryRagHitRate(
            MetricQuery query,
            List<String> readable,
            MetricDataStatus directoryStatus,
            Duration window) {
        Instant fetchFrom = query.from().minus(window.multipliedBy(2));
        List<MetricFact> facts = deduplicateFacts(repository
                .findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                        RagHitRateProjection.RAW_METRIC_ID, readable, fetchFrom, query.to())
                .stream()
                .filter(fact -> fact.getSystemKey() != null && readable.contains(fact.getSystemKey()))
                .filter(fact -> RagHitRateProjection.RAW_CANONICAL_NAME.equals(fact.getCanonicalName()))
                .filter(fact -> matches(readTags(fact.getTagsJson()), query.tags()))
                .toList(), RagHitRateProjection.RAW_CANONICAL_NAME);
        if (facts.isEmpty()) {
            return directoryStatus == null
                    ? noData(query)
                    : MetricQueryResult.empty(query, directoryStatus, "sql-rag-derived");
        }

        Map<SeriesKey, List<MetricFact>> bySeries = new LinkedHashMap<>();
        for (MetricFact fact : facts) {
            SeriesKey key = new SeriesKey(
                    fact.getSystemKey(),
                    readTags(fact.getTagsJson()), fact.getInstrument(),
                    readDoubleList(fact.getExplicitBoundsJson()));
            bySeries.computeIfAbsent(key, ignored -> new ArrayList<>()).add(fact);
        }

        List<MetricPoint> points = new ArrayList<>();
        List<Instant> evaluationTimes = evaluationTimes(query.from(), query.to(), window);
        Map<SeriesKey, SeriesIndex> indexed = indexSeries(bySeries);
        if (indexed.values().stream().anyMatch(series -> evaluationTimes.stream()
                .anyMatch(time -> mixedCumulativeGenerations(series, time, window)))) {
            return MetricQueryResult.empty(query, MetricDataStatus.UNAVAILABLE, "sql-source-series-cutover");
        }
        for (Instant evaluationTime : evaluationTimes) {
            double totalCount = 0d;
            double hitSum = 0d;
            for (Map.Entry<SeriesKey, SeriesIndex> entry : indexed.entrySet()) {
                MetricPoint raw = aggregateAt(entry.getKey(), entry.getValue(), evaluationTime, window);
                if (raw == null || raw.count() == null || raw.sum() == null
                        || !Double.isFinite(raw.count()) || !Double.isFinite(raw.sum())
                        || raw.count() <= 0d || raw.sum() < 0d || raw.sum() > raw.count()) {
                    continue;
                }
                totalCount += raw.count();
                hitSum += raw.sum();
            }
            if (totalCount <= 0d) {
                continue;
            }
            double emptyCount = totalCount - hitSum;
            points.add(new MetricPoint(
                    evaluationTime,
                    emptyCount / totalCount,
                    totalCount,
                    emptyCount,
                    null,
                    null,
                    null,
                    Map.of()));
        }
        if (points.isEmpty()) {
            return noData(query);
        }

        points.sort(Comparator.comparing(MetricPoint::timestamp));
        Instant latestObservedAt = facts.stream()
                .filter(fact -> !fact.getWindowEnd().isAfter(query.to()))
                .map(MetricFact::getObservedAt)
                .max(Comparator.naturalOrder())
                .orElse(null);
        if (latestObservedAt == null) {
            return noData(query);
        }
        long freshness = freshnessSeconds(latestObservedAt);
        Duration allowedFreshness = catalog.freshnessThreshold(
                query.metricId(), freshnessThreshold);
        MetricDataStatus status = freshness > allowedFreshness.toSeconds()
                ? MetricDataStatus.STALE : MetricDataStatus.FRESH;
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                status, latestObservedAt, freshness, "sql-rag-derived");
    }

    private MetricPoint aggregateAt(
            SeriesKey key,
            SeriesIndex series,
            Instant evaluationTime,
            Duration window) {
        Instant windowStart = evaluationTime.minus(window);
        List<MetricFact> selected = new ArrayList<>();
        int lower = upperBound(series.ends, windowStart);
        int upper = upperBound(series.ends, evaluationTime);
        if (lower == upper) {
            return null;
        }
        for (var entry : series.sources.entrySet()) {
            List<MetricFact> source = entry.getValue();
            int baseline = upperBound(series.sourceEnds.get(entry.getKey()), windowStart) - 1;
            if (baseline >= 0) selected.add(source.get(baseline));
        }
        selected.addAll(series.facts.subList(lower, upper));
        if (key.instrument() == MetricInstrument.GAUGE) {
            MetricFact latest = selected.get(selected.size() - 1);
            return new MetricPoint(
                    evaluationTime, latest.getValue(), null, null,
                    null, null, null, key.tags(), key.systemKey());
        }

        RollingAggregate aggregate = new RollingAggregate(key.bounds());
        Map<String, MetricFact> previousBySource = new LinkedHashMap<>();
        for (MetricFact current : selected) {
            String identity = sourceSeriesIdentity(current);
            MetricFact previous = previousBySource.get(identity);
            boolean beforeOrAtStart = !current.getWindowEnd().isAfter(windowStart);
            if (beforeOrAtStart) {
                previousBySource.put(identity, current);
                continue;
            }
            if (current.getTemporality() == MetricAggregationTemporality.DELTA) {
                aggregate.addRaw(current, readLongList(current.getBucketCountsJson()));
            } else if (current.getTemporality() == MetricAggregationTemporality.CUMULATIVE) {
                if (previous == null && current.getWindowStart().isBefore(windowStart)) {
                    previousBySource.put(identity, current);
                    continue;
                }
                aggregate.addCumulativeDelta(
                        previous, current,
                        previous == null ? List.of() : readLongList(previous.getBucketCountsJson()),
                        readLongList(current.getBucketCountsJson()));
            }
            previousBySource.put(identity, current);
        }
        return aggregate.freeze(evaluationTime, key.tags(), selected.get(selected.size() - 1));
    }

    private MetricQueryResult noData(MetricQuery query) {
        return MetricQueryResult.noData(query, "sql");
    }

    private static String sourceSeriesIdentity(MetricFact fact) {
        return fact.getSourceSeriesKey() == null ? "legacy" : fact.getSourceSeriesKey();
    }

    private static boolean mixedCumulativeGenerations(SeriesIndex series, Instant at, Duration window) {
        boolean legacy = false;
        boolean keyed = false;
        int upper = upperBound(series.ends, at);
        for (int i = upperBound(series.ends, at.minus(window)); i < upper; i++) {
            MetricFact fact = series.facts.get(i);
            if (fact.getTemporality() != MetricAggregationTemporality.CUMULATIVE) continue;
            if (fact.getSourceSeriesKey() == null) legacy = true;
            else keyed = true;
            if (legacy && keyed) return true;
        }
        return false;
    }

    /** Request-local index only: every source retains its own cumulative baseline. */
    private static final class SeriesIndex {
        final List<MetricFact> facts;
        final List<Instant> ends;
        final Map<String, List<MetricFact>> sources = new LinkedHashMap<>();
        final Map<String, List<Instant>> sourceEnds = new LinkedHashMap<>();
        SeriesIndex(List<MetricFact> facts) {
            this.facts = facts;
            this.ends = new ArrayList<>(facts.size());
            for (MetricFact fact : facts) {
                String source = sourceSeriesIdentity(fact);
                Instant end = fact.getWindowEnd();
                ends.add(end);
                sources.computeIfAbsent(source, ignored -> new ArrayList<>()).add(fact);
                sourceEnds.computeIfAbsent(source, ignored -> new ArrayList<>()).add(end);
            }
        }
    }

    private static Map<SeriesKey, SeriesIndex> indexSeries(Map<SeriesKey, List<MetricFact>> grouped) {
        Map<SeriesKey, SeriesIndex> indexed = new LinkedHashMap<>();
        grouped.forEach((key, facts) -> indexed.put(key, new SeriesIndex(facts)));
        return indexed;
    }

    /** First sample strictly after the boundary, preserving the (start,end] contract. */
    private static int upperBound(List<Instant> ends, Instant boundary) {
        int low = 0, high = ends.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (ends.get(middle).isAfter(boundary)) high = middle;
            else low = middle + 1;
        }
        return low;
    }

    private static boolean hasObservingWindow(List<Instant> times, Instant sampleEnd, Duration window) {
        int found = java.util.Collections.binarySearch(times, sampleEnd);
        int ceiling = found >= 0 ? found : -found - 1;
        return ceiling < times.size() && sampleEnd.isAfter(times.get(ceiling).minus(window));
    }

    private static List<MetricFact> deduplicateFacts(
            List<MetricFact> facts,
            String currentCanonicalName) {
        LinkedHashMap<FactSourceIdentity, List<MetricFact>> grouped = new LinkedHashMap<>();
        for (MetricFact fact : facts) {
            FactSourceIdentity identity = new FactSourceIdentity(
                    fact.getSystemKey(),
                    fact.getSourceSeriesKey(),
                    fact.getObservedAt(), fact.getSource(), fact.getWindowStart(), fact.getWindowEnd(),
                    fact.getAggWindow(), fact.getTagsJson(), fact.getInstrument(), fact.getTemporality());
            grouped.computeIfAbsent(identity, ignored -> new ArrayList<>()).add(fact);
        }
        List<MetricFact> unique = new ArrayList<>();
        grouped.values().forEach(group -> {
            List<MetricFact> current = group.stream()
                    .filter(fact -> currentCanonicalName.equals(fact.getCanonicalName()))
                    .toList();
            // Prefer current-name facts over equivalent legacy dual-writes.
            // Multiple current-name DELTA facts are distinct source events.
            unique.addAll(current.isEmpty() ? group : current);
        });
        return unique.stream()
                .sorted(Comparator.comparing(MetricFact::getWindowEnd)
                        .thenComparing(MetricFact::getObservedAt)
                        .thenComparing(MetricFact::getId))
                .toList();
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Metric fact serialization failed", e);
        }
    }

    private Map<String, String> readTags(String json) {
        try {
            return json == null || json.isBlank() ? Map.of() : objectMapper.readValue(json, TAG_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Metric tags deserialization failed", e);
        }
    }

    private List<Long> readLongList(String json) {
        try {
            return json == null || json.isBlank() ? List.of() : objectMapper.readValue(json, LONG_LIST_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Metric bucket counts deserialization failed", e);
        }
    }

    private List<Double> readDoubleList(String json) {
        try {
            return json == null || json.isBlank() ? List.of() : objectMapper.readValue(json, DOUBLE_LIST_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Metric bucket bounds deserialization failed", e);
        }
    }

    private static boolean matches(Map<String, String> actual, Map<String, String> expected) {
        return expected.entrySet().stream()
                .allMatch(entry -> entry.getValue().equals(actual.get(entry.getKey())));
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
        return List.copyOf(result);
    }

    private long freshnessSeconds(Instant sourceUpdatedAt) {
        return Math.max(0, Duration.between(sourceUpdatedAt, clock.instant()).toSeconds());
    }

    private static String canonicalTags(Map<String, String> tags) {
        return new java.util.TreeMap<>(tags).toString();
    }

    private record SeriesKey(
            String systemKey,
            Map<String, String> tags,
            MetricInstrument instrument,
            List<Double> bounds) {
        private SeriesKey {
            tags = Map.copyOf(tags);
            bounds = List.copyOf(bounds);
        }
    }

    private record FactSourceIdentity(
            String systemKey,
            String sourceSeriesKey,
            Instant observedAt,
            String source,
            Instant windowStart,
            Instant windowEnd,
            String window,
            String tagsJson,
            MetricInstrument instrument,
            MetricAggregationTemporality temporality) { }

    private static final class RollingAggregate {
        private final List<Double> bounds;
        private final long[] buckets;
        private double value;
        private double count;
        private double sum;
        private boolean hasValue;
        private boolean hasHistogram;

        private RollingAggregate(List<Double> bounds) {
            this.bounds = bounds;
            this.buckets = new long[bounds.isEmpty() ? 0 : bounds.size() + 1];
        }

        private void addRaw(MetricFact fact, List<Long> rawBuckets) {
            if (fact.getValue() != null) {
                value += fact.getValue();
                hasValue = true;
            }
            if (fact.getSampleCount() != null) {
                count += fact.getSampleCount();
                hasHistogram = true;
            }
            if (fact.getSampleSum() != null) {
                sum += fact.getSampleSum();
            }
            addBuckets(rawBuckets, null);
        }

        private void addCumulativeDelta(
                MetricFact previous,
                MetricFact current,
                List<Long> previousBuckets,
                List<Long> currentBuckets) {
            boolean sameEpoch = previous != null
                    && previous.getWindowStart().equals(current.getWindowStart());
            if (current.getValue() != null) {
                value += delta(previous == null ? null : previous.getValue(), current.getValue(), sameEpoch);
                hasValue = true;
            }
            if (current.getSampleCount() != null) {
                count += delta(previous == null ? null : previous.getSampleCount(), current.getSampleCount(), sameEpoch);
                hasHistogram = true;
            }
            if (current.getSampleSum() != null) {
                sum += delta(previous == null ? null : previous.getSampleSum(), current.getSampleSum(), sameEpoch);
            }
            addBuckets(currentBuckets, sameEpoch ? previousBuckets : null);
        }

        private void addBuckets(List<Long> current, List<Long> previous) {
            if (buckets.length == 0 || current.size() != buckets.length) {
                return;
            }
            for (int index = 0; index < buckets.length; index++) {
                long currentValue = current.get(index);
                long previousValue = previous != null && previous.size() == buckets.length
                        ? previous.get(index) : 0L;
                buckets[index] += currentValue >= previousValue
                        ? currentValue - previousValue : currentValue;
            }
        }

        private MetricPoint freeze(Instant timestamp, Map<String, String> tags, MetricFact latest) {
            Double resultCount = hasHistogram ? count : null;
            Double resultSum = hasHistogram ? sum : null;
            // An empty histogram window (count=0, e.g. an unchanged cumulative
            // resent by OTLP) has no mean and no distribution; Prometheus recording
            // rules omit those series too, so expose null instead of a misleading 0.
            boolean emptyHistogram = hasHistogram && count == 0;
            Double resultValue = emptyHistogram
                    ? null
                    // Keep both numeric branches boxed. Mixing a primitive histogram mean
                    // with an empty cumulative baseline branch unboxes null and throws.
                    : (hasHistogram ? Double.valueOf(sum / count) : (hasValue ? Double.valueOf(value) : null));
            boolean hasBuckets = java.util.Arrays.stream(buckets).sum() > 0;
            Double p50 = hasBuckets ? Double.valueOf(percentile(0.50))
                    : (emptyHistogram ? null : latest.getP50());
            Double p95 = hasBuckets ? Double.valueOf(percentile(0.95))
                    : (emptyHistogram ? null : latest.getP95());
            Double p99 = hasBuckets ? Double.valueOf(percentile(0.99))
                    : (emptyHistogram ? null : latest.getP99());
            return new MetricPoint(
                    timestamp, resultValue, resultCount, resultSum, p50, p95, p99, tags,
                    latest.getSystemKey());
        }

        private double percentile(double percentile) {
            long total = java.util.Arrays.stream(buckets).sum();
            if (total <= 0 || bounds.isEmpty()) {
                return 0.0;
            }
            double rank = percentile * total;
            long cumulative = 0;
            double lower = 0.0;
            for (int index = 0; index < buckets.length; index++) {
                long bucket = buckets[index];
                long next = cumulative + bucket;
                if (rank <= next) {
                    double upper = index < bounds.size()
                            ? bounds.get(index)
                            : bounds.get(bounds.size() - 1);
                    if (bucket <= 0) {
                        return upper;
                    }
                    double fraction = (rank - cumulative) / bucket;
                    return lower + Math.max(0.0, Math.min(1.0, fraction)) * (upper - lower);
                }
                cumulative = next;
                if (index < bounds.size()) {
                    lower = bounds.get(index);
                }
            }
            return bounds.get(bounds.size() - 1);
        }

        private static double delta(Double previous, double current, boolean sameEpoch) {
            if (previous == null || !sameEpoch || current < previous) {
                return current;
            }
            return current - previous;
        }
    }
}
