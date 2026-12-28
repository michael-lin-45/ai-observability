package com.observability.repository;

import com.observability.model.MetricFact;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

@Repository
public interface MetricFactRepository extends JpaRepository<MetricFact, Long> {
    List<MetricFact> findBySystemKeyAndMetricIdInAndWindowEndGreaterThanAndWindowEndLessThanEqualOrderByWindowEndAsc(
            String systemKey, Collection<String> metricIds, Instant from, Instant to);

    java.util.Optional<MetricFact> findBySystemKeyAndFingerprint(String systemKey, String fingerprint);
    // A late sample must fit both neighbours in the same registered source and OTLP epoch.
    java.util.Optional<MetricFact> findFirstBySystemKeyAndMetricIdAndSourceSeriesKeyAndTemporalityAndWindowStartAndWindowEndBeforeOrderByWindowEndDesc(
            String system, String id, String source, com.observability.metrics.MetricAggregationTemporality temporality,
            Instant start, Instant end);
    java.util.Optional<MetricFact> findFirstBySystemKeyAndMetricIdAndSourceSeriesKeyAndTemporalityAndWindowStartAndWindowEndAfterOrderByWindowEndAsc(
            String system, String id, String source, com.observability.metrics.MetricAggregationTemporality temporality,
            Instant start, Instant end);
    @Query("""
            select f.id from MetricFact f
            where f.metricId = ?1 and f.systemKey in ?2 and f.windowEnd between ?3 and ?4
            order by f.windowEnd asc, f.id asc
            """)
    List<Long> scopedWindowIds(String metricId, Collection<String> systemKeys, Instant from, Instant to);

    boolean existsByFingerprint(String fingerprint);
    boolean existsBySystemKeyAndFingerprint(String systemKey, String fingerprint);
    long countByFingerprint(String fingerprint);
    boolean existsByMetricId(String metricId);

    /**
     * Governed window read. The authorized system range is part of the predicate, so an
     * unauthorized system's facts never reach the aggregation step (R-41, I-14). Callers must pass a
     * non-empty range; an empty range is refused upstream and must not be turned into "every system".
     */
    @Query("""
            select new com.observability.model.MetricFact(
            f.id, f.fingerprint, f.systemKey, f.sourceSeriesKey,
            f.metricId, f.canonicalName, f.windowStart, f.windowEnd,
            f.aggWindow, f.value, f.sampleCount, f.sampleSum,
            f.p50, f.p95, f.p99, f.bucketCountsJson,
            f.explicitBoundsJson, f.instrument, f.temporality, f.tagsJson,
            f.source, f.status, f.observedAt, f.ingestedAt)
            from MetricFact f
            where f.metricId = ?1 and f.systemKey in ?2 and f.windowEnd between ?3 and ?4
            order by f.windowEnd asc, f.id asc
            """)
    List<MetricFact> findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
            String metricId, Collection<String> systemKeys, Instant from, Instant to);

    /**
     * Unscoped storage-level read. Kept for persistence assertions only
     * (security/RuntimeSurfaceSecurityTest); no governed query path may use it, because it carries
     * no authorization predicate.
     */
    List<MetricFact> findByMetricIdAndWindowEndBetweenOrderByWindowEndAsc(
            String metricId, Instant from, Instant to);

    /**
     * Internal closed-day rollup batch read only; never exposed to governed query APIs.
     */
    List<MetricFact> findByWindowEndBetweenOrderByWindowEndAsc(Instant from, Instant to);
}
