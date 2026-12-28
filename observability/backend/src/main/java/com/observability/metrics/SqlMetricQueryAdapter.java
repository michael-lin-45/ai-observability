package com.observability.metrics;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.history.HistoryRangeQuery;
import com.observability.model.MetricDailyRollup;
import com.observability.model.MetricFact;
import com.observability.repository.MetricDailyRollupRepository;
import com.observability.repository.MetricFactRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** SQL/信创 DB adapter; raw OTLP samples are authoritative and windows are materialized on query. */
@Component
public class SqlMetricQueryAdapter implements MetricIngestPort, MetricQueryPort {

    static final String INCOMPLETE_TIMER_BASELINE_SOURCE = "sql-cumulative-timer-baseline-missing";

    private static final TypeReference<Map<String, String>> TAG_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<Long>> LONG_LIST_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<Double>> DOUBLE_LIST_TYPE = new TypeReference<>() { };

    @Value("${observability.ingest.fixed-batch-admission:false}")
    private boolean fixedAdmission;

    private final MetricFactRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Duration freshnessThreshold;
    private final BackendMetricCatalog catalog;
    private MetricDailyRollupRepository dailyRollupRepository;
    private boolean rangeSummaryV1Enabled;
    @Autowired(required = false)
    private MetricFactWindowReader windowReader;

    @Autowired(required = false)
    void setDailyRollupRepository(MetricDailyRollupRepository dailyRollupRepository) {
        this.dailyRollupRepository = dailyRollupRepository;
    }

    @Autowired(required=false)
    void enableRangeSummaryV1(Run005RangeSummaryV1 enabled) {
        this.rangeSummaryV1Enabled = true;
    }

    void configureRangeSummary(boolean enabled) {
        this.rangeSummaryV1Enabled = enabled;
    }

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
        if (systemKey == null || systemKey.isBlank() || "UNKNOWN".equalsIgnoreCase(systemKey)) {
            throw new IllegalArgumentException("Registered metric system_key required");
        }
        boolean strict = fixedAdmission && "otlp".equals(observation.source()) && observation.sourceSeriesKey() != null
                && Set.of("RUN-011","RUN-012","REL-016","RUN-005").contains(observation.metricId());
        String fingerprint = strict ? observation.pointFingerprint() : observation.fingerprint();
        if (!strict && repository.existsBySystemKeyAndFingerprint(systemKey, fingerprint))
            return MetricIngestResult.DUPLICATE;
        MetricFact fact = new MetricFact();
        fill(fact, observation, fingerprint);
        if (strict && replay(fact)) return MetricIngestResult.DUPLICATE;
        if (strict && fact.getTemporality() == MetricAggregationTemporality.CUMULATIVE) {
            validateNeighbours(fact);
        }
        try {
            repository.saveAndFlush(fact);
            return MetricIngestResult.INSERTED;
        } catch (DataIntegrityViolationException duplicateRace) {
            if (strict ? replay(fact) : repository.existsBySystemKeyAndFingerprint(systemKey, fingerprint)) {
                return MetricIngestResult.DUPLICATE;
            }
            throw duplicateRace;
        }
    }

    private void validateNeighbours(MetricFact row) {
        repository.findFirstBySystemKeyAndMetricIdAndSourceSeriesKeyAndTemporalityAndWindowStartAndWindowEndBeforeOrderByWindowEndDesc(
                row.getSystemKey(), row.getMetricId(), row.getSourceSeriesKey(), row.getTemporality(),
                row.getWindowStart(), row.getWindowEnd()).ifPresent(prior -> requireMonotone(prior, row));
        repository.findFirstBySystemKeyAndMetricIdAndSourceSeriesKeyAndTemporalityAndWindowStartAndWindowEndAfterOrderByWindowEndAsc(
                row.getSystemKey(), row.getMetricId(), row.getSourceSeriesKey(), row.getTemporality(),
                row.getWindowStart(), row.getWindowEnd()).ifPresent(next -> requireMonotone(row, next));
    }

    private void requireMonotone(MetricFact prior, MetricFact next) {
        if (next.getInstrument() == MetricInstrument.COUNTER) {
            if (next.getValue() < prior.getValue()) throw new MetricObservation.CumulativeDecrease();
            return;
        }
        // Timer means may decrease. Only the population, duration sum and each bucket are cumulative.
        if (next.getSampleCount() < prior.getSampleCount() || next.getSampleSum() < prior.getSampleSum()
                || !java.util.Objects.equals(prior.getExplicitBoundsJson(), next.getExplicitBoundsJson())) {
            throw new MetricObservation.CumulativeDecrease();
        }
        var before = readLongList(prior.getBucketCountsJson());
        var after = readLongList(next.getBucketCountsJson());
        if (before.size() != after.size()) throw new MetricObservation.CumulativeDecrease();
        for (int i = 0; i < before.size(); i++) {
            if (after.get(i) < before.get(i)) throw new MetricObservation.CumulativeDecrease();
        }
    }

    // Caller owns the domain transaction and has already checked the predecessor.
    void writeVersion(MetricObservation observation, String fingerprint, boolean replaces) {
        MetricFact fact = replaces
                ? repository.findBySystemKeyAndFingerprint(observation.systemKey(), fingerprint).orElseThrow()
                : new MetricFact();
        fill(fact, observation, fingerprint);
        repository.saveAndFlush(fact);
    }

    private void fill(MetricFact fact, MetricObservation observation, String fingerprint) {
        fact.setSystemKey(observation.systemKey());
        fact.setSourceSeriesKey(observation.sourceSeriesKey());
        fact.setFingerprint(fingerprint);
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
        fact.setTagsJson(writeJson(MetricRangeSourceMetadata.attach(observation.tags(),
                observation.normalizedUnit(), observation.sourceStartVerified())));
        fact.setInstrument(observation.instrument());
        fact.setTemporality(observation.temporality());
        fact.setSource(observation.source());
        fact.setStatus(observation.status());
        fact.setObservedAt(observation.observedAt());
        fact.setIngestedAt(clock.instant());
    }

    private boolean replay(MetricFact point) {
        var found = repository.findBySystemKeyAndFingerprint(point.getSystemKey(), point.getFingerprint());
        if (found.isEmpty()) return false;
        var prior = found.get();
        if (!java.util.Objects.equals(prior.getValue(), point.getValue())
                || !java.util.Objects.equals(prior.getSampleCount(), point.getSampleCount())
                || !java.util.Objects.equals(prior.getSampleSum(), point.getSampleSum())
                || !java.util.Objects.equals(prior.getBucketCountsJson(), point.getBucketCountsJson())
                || !java.util.Objects.equals(prior.getExplicitBoundsJson(), point.getExplicitBoundsJson()))
            throw new MetricObservation.Conflict();
        return true;
    }

    @Override
    public MetricQueryResult query(MetricQuery query) {
        List<String> readable=query.readableSystemKeys();
        if(readable.isEmpty()) return MetricQueryResult.empty(query,MetricDataStatus.NO_DATA,"sql-scope-denied");
        // Preserve the former error order: reject unknown catalog IDs before any storage access.
        boolean privateLlmOperand = LlmLifecycleProjection.isInternalMetricId(query.metricId());
        boolean privateWave5Operand = Wave5RawLifecycleProjection.isInternalMetricId(query.metricId());
        if (privateLlmOperand) {
            if (!LlmLifecycleProjection.canonicalNameFor(query.metricId()).equals(query.canonicalName())
                    || !LlmLifecycleProjection.validFilters(query.tags())) {
                return MetricQueryResult.noData(query, "sql-private-raw");
            }
        } else if (privateWave5Operand) {
            if (!Wave5RawLifecycleProjection.canonicalNameFor(query.metricId()).equals(query.canonicalName())
                    || !Wave5RawLifecycleProjection.allowedTagsForMetricId(query.metricId())
                            .containsAll(query.tags().keySet())) {
                return MetricQueryResult.noData(query, "sql-private-raw");
            }
        } else {
            catalog.describe(query.metricId());
        }
        if ("1d".equals(query.window()) && dailyRollupRepository != null
                && !privateLlmOperand && !privateWave5Operand
                && !RagHitRateProjection.DERIVED_METRIC_ID.equals(query.metricId())) {
            MetricQueryResult rolledUp = queryWithDailyRollup(query, readable);
            if (rolledUp != null) {
                return rolledUp;
            }
        }
        // One authorized physical read per request. Partition before aggregation so independent
        // cumulative baselines, ratios, freshness and coverage keep their per-system semantics.
        Duration window = parseWindow(query.window());
        String physicalMetric = RagHitRateProjection.DERIVED_METRIC_ID.equals(query.metricId())
                ? RagHitRateProjection.RAW_METRIC_ID : query.metricId();
        Map<String, List<MetricFact>> bySystem = new LinkedHashMap<>();
        Instant start = query.from().minus(window.multipliedBy(2));
        List<MetricFact> scopedRows = windowReader == null
                ? repository.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                        physicalMetric, readable, start, query.to())
                : windowReader.read(physicalMetric, readable, start, query.to());
        for (MetricFact fact : scopedRows) {
            if (fact.getSystemKey() != null && readable.contains(fact.getSystemKey())) {
                bySystem.computeIfAbsent(fact.getSystemKey(), ignored -> new ArrayList<>()).add(fact);
            }
        }
        DecodedFacts decoded = new DecodedFacts();
        // Opt in by governed signal, independent of producer, system, vector store or index.
        if ("RUN-006".equals(query.metricId()) && "5m".equals(query.window())) {
            decoded.firstExportFrom = query.from();
        }
        java.util.function.Function<MetricQuery, MetricQueryResult> scopedRead = scoped -> {
            List<MetricFact> scopedFacts = bySystem.getOrDefault(scoped.readableSystemKeys().get(0), List.of());
            if (privateLlmOperand) {
                return queryPrivateLlmLifecycle(scoped, scopedFacts, decoded);
            }
            if (privateWave5Operand) {
                return queryPrivateWave5Lifecycle(scoped, scopedFacts, decoded);
            }
            return queryScoped(scoped, scopedFacts, decoded);
        };
        if(readable.size()==1) {
            MetricQueryResult result=scopedRead.apply(query);
            return withRangeSummary(query, result.withSourceStates(Map.of(readable.get(0),result.status())),
                    bySystem, decoded);
        }
        return withRangeSummary(query, ScopedMetricQueryResults.queryEachSystem(query,scopedRead),
                bySystem, decoded);
    }

    private MetricQueryResult withRangeSummary(MetricQuery query, MetricQueryResult result,
            Map<String,List<MetricFact>> bySystem, DecodedFacts decoded) {
        if (!"RUN-005".equals(query.metricId())) return result;
        List<MetricFact> facts = query.systemKey() == null ? List.of()
                : deduplicateFacts(bySystem.getOrDefault(query.systemKey(), List.of()).stream()
                    .filter(f -> catalog.physicalCanonicalNames(query.metricId()).contains(f.getCanonicalName()))
                    .filter(f -> matches(decoded.tags(f), query.tags())).toList(), query.canonicalName());
        return result.withRangeSummary(CumulativeTimerRangeSummary.evaluate(query, facts, clock,
                catalog.freshnessThreshold(query.metricId(), freshnessThreshold), rangeSummaryV1Enabled));
    }

    /** SQL-only private operand read. It is intentionally unreachable through catalog-backed public APIs. */
    private MetricQueryResult queryPrivateLlmLifecycle(
            MetricQuery query, List<MetricFact> prefetched, DecodedFacts decoded) {
        return queryPrivateCounterOperand(
                query, prefetched, decoded,
                LlmLifecycleProjection.canonicalNameFor(query.metricId()),
                LlmLifecycleProjection::projectTags,
                "REL-018");
    }

    private MetricQueryResult queryPrivateWave5Lifecycle(
            MetricQuery query, List<MetricFact> prefetched, DecodedFacts decoded) {
        return queryPrivateCounterOperand(
                query, prefetched, decoded,
                Wave5RawLifecycleProjection.canonicalNameFor(query.metricId()),
                Wave5RawLifecycleProjection::projectTags,
                "QLT-024");
    }

    private MetricQueryResult queryPrivateCounterOperand(
            MetricQuery query,
            List<MetricFact> prefetched,
            DecodedFacts decoded,
            String canonicalName,
            java.util.function.BiFunction<String, Map<String, String>, Map<String, String>> tagProjector,
            String freshnessMetricId) {
        List<String> readable = query.readableSystemKeys();
        if (canonicalName == null || readable.isEmpty()) {
            return MetricQueryResult.noData(query, "sql-private-raw");
        }
        Duration window = parseWindow(query.window());
        List<MetricFact> facts = deduplicateFacts(prefetched.stream()
                .filter(fact -> fact.getSystemKey() != null && readable.contains(fact.getSystemKey()))
                .filter(fact -> canonicalName.equals(fact.getCanonicalName()))
                .filter(fact -> fact.getInstrument() == MetricInstrument.COUNTER)
                .filter(fact -> fact.getTemporality() == MetricAggregationTemporality.DELTA
                        || fact.getTemporality() == MetricAggregationTemporality.CUMULATIVE)
                .filter(fact -> fact.getSource() != null && fact.getSource().startsWith("otlp-map-"))
                .filter(fact -> tagProjector.apply(canonicalName, decoded.tags(fact))
                        .equals(decoded.tags(fact)))
                .filter(fact -> "REL-018".equals(freshnessMetricId)
                        ? LlmLifecycleProjection.matchesFilters(decoded.tags(fact), query.tags())
                        : matches(decoded.tags(fact), query.tags()))
                .toList(), canonicalName);
        if (facts.isEmpty()) return MetricQueryResult.noData(query, "sql-private-raw");

        Map<SeriesKey, List<MetricFact>> bySeries = new LinkedHashMap<>();
        for (MetricFact fact : facts) {
            SeriesKey key = new SeriesKey(fact.getSystemKey(), decoded.tags(fact), fact.getInstrument(),
                    decoded.bounds(fact));
            bySeries.computeIfAbsent(key, ignored -> new ArrayList<>()).add(fact);
        }
        List<Instant> evaluationTimes = evaluationTimes(query.from(), query.to(), window);
        Map<SeriesKey, SeriesIndex> indexed = indexSeries(bySeries);
        if (indexed.values().stream().anyMatch(series -> evaluationTimes.stream()
                .anyMatch(time -> mixedCumulativeGenerations(series, time, window)))) {
            return MetricQueryResult.empty(query, MetricDataStatus.UNAVAILABLE, "sql-private-raw-source-cutover");
        }
        List<MetricPoint> points = new ArrayList<>();
        decoded.incompleteLlmWindows.clear();
        for (Map.Entry<SeriesKey, SeriesIndex> entry : indexed.entrySet()) {
            evaluateSeriesPoints(entry.getKey(), entry.getValue(), evaluationTimes, window, decoded, true, points);
        }
        if ("REL-018".equals(freshnessMetricId)) {
            // Carry per-window incompleteness to the paired evaluator even when another
            // series contributed a valid delta in the same window.
            decoded.incompleteLlmWindows.forEach((timestamp) -> points.add(
                    new MetricPoint(timestamp, null, null, null, null, null, null, Map.of(), readable.get(0))));
        }
        if (points.isEmpty()) return MetricQueryResult.noData(query, "sql-private-raw");
        points.sort(Comparator.comparing(MetricPoint::timestamp)
                .thenComparing(point -> canonicalTags(point.tags())));
        List<Instant> observingTimes = points.stream().map(MetricPoint::timestamp).toList();
        Instant latestObservedAt = facts.stream()
                .filter(fact -> !fact.getWindowEnd().isAfter(query.to()))
                .filter(fact -> hasObservingWindow(observingTimes,
                        fact.getWindowEnd(), window))
                .map(MetricFact::getObservedAt)
                .max(Comparator.naturalOrder())
                .orElseGet(() -> observingTimes.stream()
                        .max(Comparator.naturalOrder()).orElseThrow());
        MetricFact latestFact = facts.stream().filter(fact -> !fact.getWindowEnd().isAfter(query.to()))
                .max(Comparator.comparing(MetricFact::getObservedAt)).orElse(null);
        long freshness = freshnessSeconds(latestObservedAt);
        MetricDataStatus status = latestFact != null && latestFact.getStatus() != MetricDataStatus.FRESH
                ? latestFact.getStatus()
                : freshness > catalog.freshnessThreshold(freshnessMetricId, freshnessThreshold).toSeconds()
                    ? MetricDataStatus.STALE : MetricDataStatus.FRESH;
        return new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(), points,
                status, latestObservedAt, freshness, "sql-private-raw");
    }

    private MetricQueryResult queryScoped(MetricQuery query, List<MetricFact> prefetched, DecodedFacts decoded) {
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
            return queryRagHitRate(query, readable, directoryStatus, window, prefetched, decoded);
        }
        Set<String> governedNames = catalog.physicalCanonicalNames(query.metricId());
        List<MetricFact> facts = deduplicateFacts(prefetched
                .stream()
                .filter(fact -> fact.getSystemKey() != null && readable.contains(fact.getSystemKey()))
                .filter(fact -> governedNames.contains(fact.getCanonicalName()))
                .filter(fact -> matches(decoded.tags(fact), query.tags()))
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
                    decoded.tags(fact), fact.getInstrument(),
                    decoded.bounds(fact));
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
            evaluateSeriesPoints(entry.getKey(), entry.getValue(), evaluationTimes, window, decoded, false, points);
        }
        if (decoded.invalidTokenSystems.contains(readable.get(0))) {
            return MetricQueryResult.noData(query, "sql-token-safe-integer-range");
        }
        // A partial cumulative difference cannot stand in for a complete window mean.
        // Keep the stored facts intact; the caller may request a window with a real baseline.
        if (decoded.incompleteTimerSystems.contains(readable.get(0))) {
            Instant observed = facts.stream().map(MetricFact::getObservedAt)
                    .max(Comparator.naturalOrder()).orElseThrow();
            return new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(),
                    List.of(), MetricDataStatus.UNAVAILABLE, observed, freshnessSeconds(observed),
                    INCOMPLETE_TIMER_BASELINE_SOURCE);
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
                status, latestObservedAt, freshness,
                decoded.firstExportSystems.contains(readable.get(0)) ? "sql-first-export" : "sql");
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
            Duration window,
            List<MetricFact> prefetched,
            DecodedFacts decoded) {
        List<MetricFact> facts = deduplicateFacts(prefetched
                .stream()
                .filter(fact -> fact.getSystemKey() != null && readable.contains(fact.getSystemKey()))
                .filter(fact -> RagHitRateProjection.RAW_CANONICAL_NAME.equals(fact.getCanonicalName()))
                .filter(fact -> matches(decoded.tags(fact), query.tags()))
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
                    decoded.tags(fact), fact.getInstrument(),
                    decoded.bounds(fact));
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
                MetricPoint raw = aggregateAt(entry.getKey(), entry.getValue(), evaluationTime, window, decoded);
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
            String pointSystemKey = readable.size() == 1 ? readable.get(0) : query.systemKey();
            points.add(new MetricPoint(
                    evaluationTime,
                    emptyCount / totalCount,
                    totalCount,
                    emptyCount,
                    null,
                    null,
                    null,
                    Map.of(),
                    pointSystemKey,
                    "rag-hit-rate-v1"));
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
            Duration window,
            DecodedFacts decoded) {
        AggregatedWindow aggregated = aggregateAtDetailed(key, series, evaluationTime, window, decoded);
        return aggregated == null ? null : aggregated.point();
    }

    private AggregatedWindow aggregateAtDetailed(
            SeriesKey key,
            SeriesIndex series,
            Instant evaluationTime,
            Duration window,
            DecodedFacts decoded) {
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
            return new AggregatedWindow(new MetricPoint(
                    evaluationTime, latest.getValue(), null, null,
                    null, null, null, key.tags(), key.systemKey()), List.of());
        }

        boolean safeTokens = "mobile-bank-jiuwen-java".equals(key.systemKey())
                && selected.stream().allMatch(f -> "RUN-011".equals(f.getMetricId()) || "RUN-012".equals(f.getMetricId()));
        RollingAggregate aggregate = new RollingAggregate(key.bounds(), safeTokens);
        Map<String, MetricFact> previousBySource = new LinkedHashMap<>();
        try {
        for (MetricFact current : selected) {
            String identity = sourceSeriesIdentity(current);
            MetricFact previous = previousBySource.get(identity);
            boolean beforeOrAtStart = !current.getWindowEnd().isAfter(windowStart);
            if (beforeOrAtStart) {
                previousBySource.put(identity, current);
                continue;
            }
            if (current.getTemporality() == MetricAggregationTemporality.DELTA) {
                aggregate.addRaw(current, decoded.buckets(current));
            } else if (current.getTemporality() == MetricAggregationTemporality.CUMULATIVE) {
                if (fixedAdmission && "otlp".equals(current.getSource()) && current.getSourceSeriesKey() != null
                        && Set.of("RUN-011","RUN-012","REL-016","RUN-005").contains(current.getMetricId())) {
                    // Do not charge a new window for activity that may predate its left edge.
                    // The first sample after a gap is still a baseline for the next difference.
                    if (previous != null && (previous.getWindowEnd().isBefore(windowStart)
                            || previous.getTemporality() != current.getTemporality()
                            || !previous.getWindowStart().equals(current.getWindowStart()))) previous = null;
                }
                if (previous == null && current.getWindowStart().isBefore(windowStart)
                        && !decoded.acceptFirstExport(current, window)) {
                    if (LlmLifecycleProjection.isInternalMetricId(current.getMetricId())
                            && current.getValue() != null && current.getValue() > 0d) {
                        decoded.incompleteLlmWindows.add(evaluationTime);
                    }
                    if (key.instrument() == MetricInstrument.TIMER
                            && ((current.getSampleCount() != null && current.getSampleCount() > 0)
                            || (current.getSampleSum() != null && current.getSampleSum() != 0)
                            || decoded.buckets(current).stream().anyMatch(count -> count > 0))) {
                        decoded.incompleteTimerSystems.add(key.systemKey());
                    }
                    previousBySource.put(identity, current);
                    continue;
                }
                aggregate.addCumulativeDelta(
                        previous, current,
                        previous == null ? List.of() : decoded.buckets(previous),
                        decoded.buckets(current));
            }
            previousBySource.put(identity, current);
        }
        return new AggregatedWindow(
                aggregate.freeze(evaluationTime, key.tags(), selected.get(selected.size() - 1)),
                aggregate.mergedBucketList());
        } catch (TokenSafeIntegerRangeExceeded unsupported) {
            decoded.invalidTokenSystems.add(key.systemKey());
            return null;
        }
    }

    /**
     * Hybrid 1d read: reads pre-aggregated closed historical days from {@code metric_daily_rollup}
     * and only queries {@code metric_fact} for uncovered days (typically open T0). Returns {@code null}
     * when no pre-aggregated rows exist so the caller falls back transparently to live {@code metric_fact}.
     */
    private MetricQueryResult queryWithDailyRollup(MetricQuery query, List<String> readable) {
        if (FixedBatchQuery.RAW.contains(query.metricId()) && query.from().isBefore(query.to())) {
            if (readable.size() == 1) {
                String system = readable.get(0);
                var result = additiveHistory(query, system);
                return result.withSourceStates(Map.of(system, result.status()));
            }
            return ScopedMetricQueryResults.queryEachSystem(query, q -> additiveHistory(q, q.systemKey()));
        }
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(query.metricId());
        Set<String> governedNames = catalog.physicalCanonicalNames(query.metricId());
        Instant todayStart = clock.instant().truncatedTo(ChronoUnit.DAYS);
        Instant rollupUpper = query.to().isBefore(todayStart) ? query.to() : todayStart;
        if (rollupUpper.isBefore(query.from())) {
            return null;
        }
        List<MetricDailyRollup> rollups = dailyRollupRepository
                .findByMetricIdAndSystemKeyInAndDayEndBetweenOrderByDayEndAsc(
                        query.metricId(), readable, query.from(), rollupUpper)
                .stream()
                .filter(row -> row.getSystemKey() != null && readable.contains(row.getSystemKey()))
                .filter(row -> governedNames.contains(row.getCanonicalName()))
                .filter(row -> matches(readTags(row.getTagsJson()), query.tags()))
                .toList();
        if (rollups.isEmpty()) {
            return null;
        }

        List<MetricPoint> points = new ArrayList<>();
        Set<Instant> coveredDays = new HashSet<>();
        Instant latestObservedAt = null;
        MetricDataStatus latestStatus = MetricDataStatus.FRESH;
        for (MetricDailyRollup row : rollups) {
            Map<String, String> tags = readTags(row.getTagsJson());
            MetricPoint point = new MetricPoint(
                    row.getDayEnd(), row.getValue(), row.getSampleCount(), row.getSampleSum(),
                    row.getP50(), row.getP95(), row.getP99(), tags, row.getSystemKey());
            if (point.hasObservation()) {
                points.add(point);
            }
            coveredDays.add(row.getDayEnd());
            if (row.getLatestObservedAt() != null
                    && (latestObservedAt == null || row.getLatestObservedAt().isAfter(latestObservedAt))) {
                latestObservedAt = row.getLatestObservedAt();
                latestStatus = row.getStatus() == null ? MetricDataStatus.FRESH : row.getStatus();
            }
        }

        Duration step = Duration.ofDays(1);
        List<Instant> allTimes = evaluationTimes(query.from(), query.to(), step);
        List<Instant> uncoveredTimes = allTimes.stream().filter(t -> !coveredDays.contains(t)).toList();
        if (!uncoveredTimes.isEmpty()) {
            for (List<Instant> segment : contiguousSegments(uncoveredTimes, step)) {
                Instant tailFrom = segment.get(0);
                Instant tailTo = segment.get(segment.size() - 1);
                List<MetricFact> tailFacts = deduplicateFacts(
                        repository.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                                        query.metricId(), readable, tailFrom.minus(step.multipliedBy(2)), tailTo)
                                .stream()
                                .filter(fact -> fact.getSystemKey() != null && readable.contains(fact.getSystemKey()))
                                .filter(fact -> governedNames.contains(fact.getCanonicalName()))
                                .toList(),
                        query.canonicalName());
                if (tailFacts.isEmpty()) {
                    continue;
                }
                DecodedFacts decoded = new DecodedFacts();
                Map<SeriesKey, List<MetricFact>> bySeries = new LinkedHashMap<>();
                for (MetricFact fact : tailFacts) {
                    if (!matches(decoded.tags(fact), query.tags())) continue;
                    SeriesKey key = new SeriesKey(
                            fact.getSystemKey(), decoded.tags(fact), fact.getInstrument(), decoded.bounds(fact));
                    bySeries.computeIfAbsent(key, ignored -> new ArrayList<>()).add(fact);
                }
                Map<SeriesKey, SeriesIndex> indexed = indexSeries(bySeries);
                for (Map.Entry<SeriesKey, SeriesIndex> entry : indexed.entrySet()) {
                    evaluateSeriesPoints(entry.getKey(), entry.getValue(), segment, step, decoded, true, points);
                }
                for (MetricFact fact : tailFacts) {
                    if (!fact.getWindowEnd().isAfter(query.to())
                            && (latestObservedAt == null || fact.getObservedAt().isAfter(latestObservedAt))) {
                        latestObservedAt = fact.getObservedAt();
                        latestStatus = fact.getStatus();
                    }
                }
            }
        }

        if (points.isEmpty() || latestObservedAt == null) {
            return descriptor.directoryDataStatus() == null
                    ? noData(query)
                    : MetricQueryResult.empty(query, descriptor.directoryDataStatus(), "catalog");
        }
        points.sort(Comparator.comparing(MetricPoint::timestamp)
                .thenComparing(point -> canonicalTags(point.tags()))
                .thenComparing(point -> String.valueOf(point.systemKey())));
        long freshness = freshnessSeconds(latestObservedAt);
        Duration allowedFreshness = catalog.freshnessThreshold(query.metricId(), freshnessThreshold);
        MetricDataStatus status = latestStatus == MetricDataStatus.FRESH
                && freshness > allowedFreshness.toSeconds()
                ? MetricDataStatus.STALE : latestStatus;
        Map<String, MetricDataStatus> sourceStates = new LinkedHashMap<>();
        for (String sys : readable) {
            sourceStates.put(sys, status);
        }
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), List.copyOf(points),
                status, latestObservedAt, freshness, "sql-daily-rollup")
                .withSourceStates(sourceStates);
    }

    /** Legacy trend only. No revision or completeness certificate is stored on a daily row.
     * Reconcile by UTC slice and series, retaining expired whole days as historical observations.
     * Never synthesize a verified range summary from these rows. */
    private MetricQueryResult additiveHistory(MetricQuery query, String system) {
        var scope = new HistoryRangeQuery.Scope(system, query.metricId(), query.tags());
        var slices = HistoryRangeQuery.slices(scope, query.from(), query.to());
        Set<String> names = catalog.physicalCanonicalNames(query.metricId());
        Instant today = clock.instant().truncatedTo(ChronoUnit.DAYS);
        Instant upper = query.to().isBefore(today) ? query.to() : today;
        record DaySeries(Instant end, SeriesKey series) {}
        Map<DaySeries, MetricDailyRollup> closed = new LinkedHashMap<>();
        if (upper.isAfter(query.from())) {
            for (var row : dailyRollupRepository.findByMetricIdAndSystemKeyInAndDayEndBetweenOrderByDayEndAsc(
                    query.metricId(), List.of(system), query.from(), upper)) {
                if (!system.equals(row.getSystemKey()) || !names.contains(row.getCanonicalName())
                        || row.getDayStart().isBefore(query.from()) || row.getDayEnd().isAfter(upper)
                        || !row.getDayStart().equals(row.getDayStart().truncatedTo(ChronoUnit.DAYS))
                        || !row.getDayStart().plus(Duration.ofDays(1)).equals(row.getDayEnd())) continue;
                var tags = readTags(row.getTagsJson());
                if (!matches(tags, query.tags())) continue;
                var key = new DaySeries(row.getDayEnd(), new SeriesKey(system, tags,
                        row.getInstrument(), readDoubleList(row.getExplicitBoundsJson())));
                // Do not add historical aliases to the current canonical series.
                closed.merge(key, row, (a, b) -> query.canonicalName().equals(b.getCanonicalName()) ? b : a);
            }
        }
        List<MetricPoint> points = new ArrayList<>();
        Instant latest = null;
        MetricDataStatus state = MetricDataStatus.FRESH;
        // Reuse the same predecessor scan within a week. Never load 90 days of detail at once.
        Map<SeriesKey, SeriesIndex> indexed = Map.of();
        DecodedFacts decoded = new DecodedFacts();
        for (int i = 0; i < slices.size(); i++) {
            var slice = slices.get(i);
            Instant end = slice.toInclusive();
            Duration width = Duration.between(slice.fromExclusive(), end);
            if (i % 7 == 0) {
                decoded = new DecodedFacts();
                Instant last = slices.get(Math.min(i + 6, slices.size() - 1)).toInclusive();
                indexed = historicalSeries(query, system, names, slice.fromExclusive(), last, decoded);
            }
            for (var entry : indexed.entrySet()) {
                var series = entry.getValue();
                int lo = upperBound(series.ends, slice.fromExclusive()), hi = upperBound(series.ends, end);
                if (lo == hi) continue;
                var key = new DaySeries(end, entry.getKey());
                var day = closed.get(key);
                var detail = series.facts.subList(lo, hi);
                // An older partial retention tail must not overwrite a materialized day.
                if (day != null && day.getRolledUpAt() != null && detail.stream().allMatch(f ->
                        f.getIngestedAt() != null && !f.getIngestedAt().isAfter(day.getRolledUpAt()))) continue;
                closed.remove(key);
                if (mixedCumulativeGenerations(series, end, width)) {
                    return MetricQueryResult.unavailable(query, "sql-source-series-cutover");
                }
                var point = aggregateAt(entry.getKey(), series, end, width, decoded);
                if (point == null || !point.hasObservation()) continue;
                points.add(point);
                for (var fact : detail) {
                    if (latest == null || fact.getObservedAt().isAfter(latest)) {
                        latest = fact.getObservedAt();
                        state = fact.getStatus();
                    }
                }
            }
            if (decoded.invalidTokenSystems.contains(system)) {
                return MetricQueryResult.noData(query, "sql-token-safe-integer-range");
            }
        }
        for (var entry : closed.entrySet()) {
            var row = entry.getValue();
            var point = new MetricPoint(row.getDayEnd(), row.getValue(), row.getSampleCount(), row.getSampleSum(),
                    row.getP50(), row.getP95(), row.getP99(), entry.getKey().series().tags(), system);
            if (!point.hasObservation()) continue;
            points.add(point);
            if (row.getLatestObservedAt() != null && (latest == null || row.getLatestObservedAt().isAfter(latest))) {
                latest = row.getLatestObservedAt();
                state = row.getStatus() == null ? MetricDataStatus.FRESH : row.getStatus();
            }
        }
        if (points.isEmpty() || latest == null) return noData(query);
        points.sort(Comparator.comparing(MetricPoint::timestamp).thenComparing(p -> canonicalTags(p.tags())));
        long age = freshnessSeconds(latest);
        if (state == MetricDataStatus.FRESH && age > catalog.freshnessThreshold(query.metricId(), freshnessThreshold).toSeconds()) {
            state = MetricDataStatus.STALE;
        }
        return new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(), List.copyOf(points),
                state, latest, age, closed.isEmpty() ? "sql" : "sql-daily-rollup");
    }

    private Map<SeriesKey, SeriesIndex> historicalSeries(MetricQuery query, String system, Set<String> names,
                                                        Instant start, Instant end, DecodedFacts decoded) {
        var facts = deduplicateFacts(repository.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                query.metricId(), List.of(system), start.minus(Duration.ofDays(2)), end).stream()
                .filter(f -> system.equals(f.getSystemKey()) && names.contains(f.getCanonicalName()))
                .filter(f -> matches(decoded.tags(f), query.tags())).toList(), query.canonicalName());
        Map<SeriesKey, List<MetricFact>> groups = new LinkedHashMap<>();
        for (var fact : facts) {
            var key = new SeriesKey(system, decoded.tags(fact), fact.getInstrument(), decoded.bounds(fact));
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(fact);
        }
        return indexSeries(groups);
    }

    /**
     * Aggregates raw {@code metric_fact} rows for a single closed UTC day {@code (dayEnd - 1d, dayEnd]}
     * (caller passes facts including up to 2d prior baseline for cumulative deltas).
     */
    List<DailyRollupCandidate> aggregateClosedDay(List<MetricFact> rawFacts, Instant dayEnd) {
        if (rawFacts == null || rawFacts.isEmpty()) {
            return List.of();
        }
        Duration day = Duration.ofDays(1);
        Instant dayStart = dayEnd.minus(day);
        Map<String, List<MetricFact>> byMetricCanonical = new LinkedHashMap<>();
        for (MetricFact fact : rawFacts) {
            if (fact.getSystemKey() == null || fact.getMetricId() == null || fact.getCanonicalName() == null) {
                continue;
            }
            String groupKey = fact.getSystemKey() + "|" + fact.getMetricId() + "|" + fact.getCanonicalName();
            byMetricCanonical.computeIfAbsent(groupKey, ignored -> new ArrayList<>()).add(fact);
        }
        List<DailyRollupCandidate> candidates = new ArrayList<>();
        DecodedFacts decoded = new DecodedFacts();
        for (List<MetricFact> group : byMetricCanonical.values()) {
            String canonicalName = group.get(0).getCanonicalName();
            String metricId = group.get(0).getMetricId();
            List<MetricFact> deduped = deduplicateFacts(group, canonicalName);
            Map<SeriesKey, List<MetricFact>> bySeries = new LinkedHashMap<>();
            for (MetricFact fact : deduped) {
                SeriesKey key = new SeriesKey(
                        fact.getSystemKey(), decoded.tags(fact), fact.getInstrument(), decoded.bounds(fact));
                bySeries.computeIfAbsent(key, ignored -> new ArrayList<>()).add(fact);
            }
            Map<SeriesKey, SeriesIndex> indexed = indexSeries(bySeries);
            for (Map.Entry<SeriesKey, SeriesIndex> entry : indexed.entrySet()) {
                SeriesKey key = entry.getKey();
                SeriesIndex series = entry.getValue();
                if (mixedCumulativeGenerations(series, dayEnd, day)) {
                    continue;
                }
                AggregatedWindow aggregated = aggregateAtDetailed(key, series, dayEnd, day, decoded);
                if (aggregated == null || aggregated.point() == null || !aggregated.point().hasObservation()) {
                    continue;
                }
                Instant latestObserved = series.facts.stream()
                        .filter(f -> f.getWindowEnd().isAfter(dayStart) && !f.getWindowEnd().isAfter(dayEnd))
                        .map(MetricFact::getObservedAt)
                        .max(Comparator.naturalOrder())
                        .orElse(dayEnd);
                MetricDataStatus status = series.facts.stream()
                        .filter(f -> f.getWindowEnd().isAfter(dayStart) && !f.getWindowEnd().isAfter(dayEnd))
                        .max(Comparator.comparing(MetricFact::getObservedAt))
                        .map(MetricFact::getStatus)
                        .orElse(MetricDataStatus.FRESH);
                candidates.add(new DailyRollupCandidate(
                        key.systemKey(),
                        metricId,
                        canonicalName,
                        dayStart,
                        dayEnd,
                        key.instrument(),
                        writeJson(new java.util.TreeMap<>(key.tags())),
                        aggregated.point(),
                        aggregated.mergedBuckets().isEmpty() ? null : writeJson(aggregated.mergedBuckets()),
                        key.bounds().isEmpty() ? null : writeJson(key.bounds()),
                        status,
                        latestObserved));
            }
        }
        return candidates;
    }

    private record AggregatedWindow(MetricPoint point, List<Long> mergedBuckets) {}

    record DailyRollupCandidate(
            String systemKey,
            String metricId,
            String canonicalName,
            Instant dayStart,
            Instant dayEnd,
            MetricInstrument instrument,
            String tagsJson,
            MetricPoint point,
            String bucketCountsJson,
            String explicitBoundsJson,
            MetricDataStatus status,
            Instant latestObservedAt) {}

    private MetricQueryResult noData(MetricQuery query) {
        return MetricQueryResult.noData(query, "sql");
    }

    /** Owned only by a single query; neither entities nor decoded values survive into another request. */
    private final class DecodedFacts {
        private Instant firstExportFrom;
        private final Set<String> firstExportSystems = new java.util.HashSet<>();

        // The first OTLP interval may straddle an internal step. Attribute it once
        // to its export end, never split it or assume a baseline outside the request.
        boolean acceptFirstExport(MetricFact row, Duration step) {
            if (firstExportFrom == null || row.getInstrument() != MetricInstrument.TIMER
                    || !"otlp".equals(row.getSource()) || row.getSourceSeriesKey() == null
                    || !row.getSourceSeriesKey().matches("[0-9a-f]{64}")
                    || row.getWindowStart().isBefore(firstExportFrom)
                    || row.getWindowStart().isBefore(row.getWindowEnd().minus(step))
                    || row.getSampleCount() == null || !Double.isFinite(row.getSampleCount())
                    || row.getSampleCount() <= 0 || row.getSampleCount() != Math.rint(row.getSampleCount())
                    || row.getSampleSum() == null || !Double.isFinite(row.getSampleSum())
                    || row.getSampleSum() < 0) return false;
            firstExportSystems.add(row.getSystemKey());
            return true;
        }

        // Request-local, partitioned by authorized system: never poison another system's read.
        private final Set<String> incompleteTimerSystems = new java.util.HashSet<>();
        private final Set<Instant> incompleteLlmWindows = new java.util.HashSet<>();
        private final Set<String> invalidTokenSystems = new java.util.HashSet<>();
        private final Map<String, Map<String, String>> tags = new HashMap<>();
        private final Map<String, List<Double>> bounds = new HashMap<>();
        private final Map<String, List<Long>> buckets = new HashMap<>();
        Map<String, String> tags(MetricFact fact) {
            return tags.computeIfAbsent(fact.getTagsJson(), SqlMetricQueryAdapter.this::readTags);
        }
        List<Double> bounds(MetricFact fact) {
            return bounds.computeIfAbsent(fact.getExplicitBoundsJson(), SqlMetricQueryAdapter.this::readDoubleList);
        }
        List<Long> buckets(MetricFact fact) {
            return buckets.computeIfAbsent(fact.getBucketCountsJson(), SqlMetricQueryAdapter.this::readLongList);
        }
    }

    private static String sourceSeriesIdentity(MetricFact fact) {
        return fact.getSourceSeriesKey() == null ? "legacy" : fact.getSourceSeriesKey();
    }

    private void evaluateSeriesPoints(
            SeriesKey key,
            SeriesIndex series,
            List<Instant> evaluationTimes,
            Duration window,
            DecodedFacts decoded,
            boolean requireObservation,
            List<MetricPoint> out) {
        if (series.ends.isEmpty() || evaluationTimes.isEmpty()) {
            return;
        }
        for (int idx = 0; idx < evaluationTimes.size(); idx++) {
            Instant evaluationTime = evaluationTimes.get(idx);
            int nextFactIdx = upperBound(series.ends, evaluationTime.minus(window));
            if (nextFactIdx >= series.ends.size()) {
                break;
            }
            Instant nextFactEnd = series.ends.get(nextFactIdx);
            if (nextFactEnd.isAfter(evaluationTime)) {
                int found = java.util.Collections.binarySearch(evaluationTimes, nextFactEnd);
                int ceiling = found >= 0 ? found : -found - 1;
                if (ceiling > idx) {
                    idx = ceiling - 1;
                    continue;
                }
            }
            MetricPoint point = aggregateAt(key, series, evaluationTime, window, decoded);
            if (point != null && (!requireObservation || point.hasObservation())) {
                out.add(point);
            }
        }
    }

    private static List<List<Instant>> contiguousSegments(List<Instant> sortedTimes, Duration step) {
        List<List<Instant>> segments = new ArrayList<>();
        List<Instant> current = new ArrayList<>();
        for (Instant time : sortedTimes) {
            if (!current.isEmpty() && !time.equals(current.get(current.size() - 1).plus(step))) {
                segments.add(List.copyOf(current));
                current = new ArrayList<>();
            }
            current.add(time);
        }
        if (!current.isEmpty()) {
            segments.add(List.copyOf(current));
        }
        return segments;
    }

    private static boolean mixedCumulativeGenerations(SeriesIndex series, Instant at, Duration window) {
        if (!series.couldHaveMixedCumulative) {
            return false;
        }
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
        final boolean couldHaveMixedCumulative;
        SeriesIndex(List<MetricFact> facts) {
            this.facts = facts;
            this.ends = new ArrayList<>(facts.size());
            boolean hasLegacyCumulative = false;
            boolean hasKeyedCumulative = false;
            for (MetricFact fact : facts) {
                String source = sourceSeriesIdentity(fact);
                Instant end = fact.getWindowEnd();
                ends.add(end);
                sources.computeIfAbsent(source, ignored -> new ArrayList<>()).add(fact);
                sourceEnds.computeIfAbsent(source, ignored -> new ArrayList<>()).add(end);
                if (fact.getTemporality() == MetricAggregationTemporality.CUMULATIVE) {
                    if (fact.getSourceSeriesKey() == null) hasLegacyCumulative = true;
                    else hasKeyedCumulative = true;
                }
            }
            this.couldHaveMixedCumulative = hasLegacyCumulative && hasKeyedCumulative;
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
            Map<String,String> tags = json == null || json.isBlank() ? new LinkedHashMap<>()
                    : new LinkedHashMap<>(objectMapper.readValue(json, TAG_TYPE));
            tags.remove(MetricRangeSourceMetadata.KEY);
            return Map.copyOf(tags);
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

    private static final class TokenSafeIntegerRangeExceeded extends RuntimeException { }
    private static long requireSafeTokenValue(Double value) {
        if (value == null || !Double.isFinite(value) || value < 0d || value > 9_007_199_254_740_991d
                || Math.rint(value) != value) throw new TokenSafeIntegerRangeExceeded();
        return value.longValue();
    }

    private static final class RollingAggregate {
        private final List<Double> bounds;
        private final boolean safeTokens;
        private long safeTokenTotal;
        private final long[] buckets;
        private double value;
        private double count;
        private double sum;
        private boolean hasValue;
        private boolean hasHistogram;

        private RollingAggregate(List<Double> bounds) { this(bounds, false); }

        private RollingAggregate(List<Double> bounds, boolean safeTokens) {
            this.safeTokens = safeTokens;
            this.bounds = bounds;
            this.buckets = new long[bounds.isEmpty() ? 0 : bounds.size() + 1];
        }

        private void addRaw(MetricFact fact, List<Long> rawBuckets) {
            if (fact.getValue() != null) {
                if (safeTokens) addSafeTokens(fact.getValue()); else value += fact.getValue();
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
                if (safeTokens) {
                    requireSafeTokenValue(current.getValue());
                    if (previous != null) requireSafeTokenValue(previous.getValue());
                    addSafeTokens(delta(previous == null ? null : previous.getValue(), current.getValue(), sameEpoch));
                } else value += delta(previous == null ? null : previous.getValue(), current.getValue(), sameEpoch);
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

        private void addSafeTokens(Double addition) {
            long increment = requireSafeTokenValue(addition);
            if (safeTokenTotal > 9_007_199_254_740_991L - increment) throw new TokenSafeIntegerRangeExceeded();
            safeTokenTotal += increment;
            value = safeTokenTotal;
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

        private List<Long> mergedBucketList() {
            if (buckets.length == 0 || Arrays.stream(buckets).sum() <= 0) {
                return List.of();
            }
            List<Long> copy = new ArrayList<>(buckets.length);
            for (long b : buckets) {
                copy.add(b);
            }
            return copy;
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
