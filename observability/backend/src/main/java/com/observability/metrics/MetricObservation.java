package com.observability.metrics;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Immutable authoritative metric fact produced independently of Prometheus. */
public record MetricObservation(
        String fingerprint,
        String metricId,
        String canonicalName,
        Instant windowStart,
        Instant windowEnd,
        String window,
        Double value,
        Double count,
        Double sum,
        Double p50,
        Double p95,
        Double p99,
        List<Long> bucketCounts,
        List<Double> explicitBounds,
        Map<String, String> tags,
        MetricInstrument instrument,
        MetricAggregationTemporality temporality,
        String source,
        MetricDataStatus status,
        Instant observedAt,
        String systemKey,
        String sourceSeriesKey,
        String normalizedUnit, Boolean sourceStartVerified) {

    /** Legacy producers have no persisted unit attestation; range summaries refuse it. */
    public MetricObservation(String fingerprint, String metricId, String canonicalName,
            Instant windowStart, Instant windowEnd, String window, Double value, Double count, Double sum,
            Double p50, Double p95, Double p99, List<Long> bucketCounts, List<Double> explicitBounds,
            Map<String,String> tags, MetricInstrument instrument, MetricAggregationTemporality temporality,
            String source, MetricDataStatus status, Instant observedAt, String systemKey, String sourceSeriesKey) {
        this(fingerprint,metricId,canonicalName,windowStart,windowEnd,window,value,count,sum,p50,p95,p99,
                bucketCounts,explicitBounds,tags,instrument,temporality,source,status,observedAt,systemKey,sourceSeriesKey,null,null);
    }

    public MetricObservation {
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(metricId, "metricId");
        Objects.requireNonNull(canonicalName, "canonicalName");
        Objects.requireNonNull(windowStart, "windowStart");
        Objects.requireNonNull(windowEnd, "windowEnd");
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(instrument, "instrument");
        Objects.requireNonNull(temporality, "temporality");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(observedAt, "observedAt");
        tags = tags == null ? Map.of() : Map.copyOf(tags);
        bucketCounts = bucketCounts == null ? List.of() : List.copyOf(bucketCounts);
        explicitBounds = explicitBounds == null ? List.of() : List.copyOf(explicitBounds);
    }

    public static MetricObservation create(
            String metricId,
            String canonicalName,
            Instant windowStart,
            Instant windowEnd,
            String window,
            Double value,
            Double count,
            Double sum,
            Double p50,
            Double p95,
            Double p99,
            Map<String, String> tags,
            String source,
            MetricDataStatus status,
            Instant observedAt) {
        Map<String, String> safeTags = tags == null ? Map.of() : Map.copyOf(tags);
        String material = String.join("|",
                safe(metricId), safe(canonicalName), safe(windowStart), safe(windowEnd), safe(window),
                safe(value), safe(count), safe(sum), safe(p50), safe(p95), safe(p99),
                canonicalTags(safeTags), safe(source), safe(status), safe(observedAt));
        return new MetricObservation(
                sha256(material), metricId, canonicalName, windowStart, windowEnd, window,
                value, count, sum, p50, p95, p99, List.of(), List.of(), safeTags,
                count == null ? MetricInstrument.GAUGE : MetricInstrument.TIMER,
                MetricAggregationTemporality.DELTA,
                source, status, observedAt, null, null);
    }

    public static MetricObservation createRaw(
            String metricId,
            String canonicalName,
            Instant windowStart,
            Instant windowEnd,
            String window,
            Double value,
            Double count,
            Double sum,
            Double p50,
            Double p95,
            Double p99,
            List<Long> bucketCounts,
            List<Double> explicitBounds,
            Map<String, String> tags,
            MetricInstrument instrument,
            MetricAggregationTemporality temporality,
            String source,
            MetricDataStatus status,
            Instant observedAt) {
        Map<String, String> safeTags = tags == null ? Map.of() : Map.copyOf(tags);
        List<Long> safeCounts = bucketCounts == null ? List.of() : List.copyOf(bucketCounts);
        List<Double> safeBounds = explicitBounds == null ? List.of() : List.copyOf(explicitBounds);
        String material = String.join("|",
                safe(metricId), safe(canonicalName), safe(windowStart), safe(windowEnd), safe(window),
                safe(value), safe(count), safe(sum), safe(p50), safe(p95), safe(p99),
                safe(safeCounts), safe(safeBounds), canonicalTags(safeTags),
                safe(instrument), safe(temporality), safe(source), safe(status), safe(observedAt));
        return new MetricObservation(
                sha256(material), metricId, canonicalName, windowStart, windowEnd, window,
                value, count, sum, p50, p95, p99, safeCounts, safeBounds, safeTags,
                instrument, temporality, source, status, observedAt, null, null);
    }

    /**
     * Adds a durable source-event identity to the storage fingerprint without
     * exposing that high-cardinality identity as a metric tag.
     */
    public MetricObservation withSourceIdentity(String sourceIdentity) {
        if (sourceIdentity == null || sourceIdentity.isBlank()) {
            throw new IllegalArgumentException("Metric source identity must not be blank");
        }
        return new MetricObservation(
                sha256(fingerprint + "|" + sourceIdentity.trim()),
                metricId, canonicalName, windowStart, windowEnd, window,
                value, count, sum, p50, p95, p99, bucketCounts, explicitBounds,
                tags, instrument, temporality, source, status, observedAt, systemKey, sourceSeriesKey, normalizedUnit, sourceStartVerified);
    }

    /** Storage dimension only. The fingerprint material is intentionally unchanged. */
    public MetricObservation withSystemKey(String replacement) {
        return new MetricObservation(
                fingerprint, metricId, canonicalName, windowStart, windowEnd, window,
                value, count, sum, p50, p95, p99, bucketCounts, explicitBounds,
                tags, instrument, temporality, source, status, observedAt, replacement, sourceSeriesKey, normalizedUnit, sourceStartVerified);
    }

    /** Private series identity survives governed label projection; never becomes a query tag. */
    public MetricObservation withSourceSeriesKey(String key) {
        if (key == null || !key.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Source series key must be a SHA-256 digest");
        }
        return new MetricObservation(sha256(fingerprint + "|series|" + key), metricId, canonicalName,
                windowStart, windowEnd, window, value, count, sum, p50, p95, p99,
                bucketCounts, explicitBounds, tags, instrument, temporality, source, status, observedAt, systemKey, key, normalizedUnit, sourceStartVerified);
    }

    /** Provenance-only update; keep the idempotency identity stable across profile revisions. */
    public MetricObservation withSourceProvenance(String replacement) {
        if (replacement == null || replacement.isBlank()) {
            throw new IllegalArgumentException("Metric source provenance must not be blank");
        }
        return new MetricObservation(
                fingerprint, metricId, canonicalName, windowStart, windowEnd, window,
                value, count, sum, p50, p95, p99, bucketCounts, explicitBounds,
                tags, instrument, temporality, replacement, status, observedAt, systemKey, sourceSeriesKey, normalizedUnit, sourceStartVerified);
    }

    /** Called only after ingest has normalized values/bounds against the governed catalog. */
    public MetricObservation withNormalizedUnit(String unit, boolean verifiedStart) {
        if (!"ms".equals(unit)) throw new IllegalArgumentException("RUN-005 normalized unit must be ms");
        return new MetricObservation(sha256(fingerprint + "|normalized-unit|" + unit + "|start-verified|" + verifiedStart), metricId,canonicalName,
                windowStart,windowEnd,window,value,count,sum,p50,p95,p99,bucketCounts,explicitBounds,tags,
                instrument,temporality,source,status,observedAt,systemKey,sourceSeriesKey,unit,verifiedStart);
    }

    public static final class CumulativeDecrease extends IllegalArgumentException {
        public CumulativeDecrease() { super("CUMULATIVE_DECREASE"); }
    }

    public static final class Conflict extends IllegalArgumentException {
        public Conflict() { super("POINT_CONFLICT"); }
    }

    /** Isolated writer only. The unique constraint arbitrates concurrent claims for the same point. */
    String pointFingerprint() {
        return sha256(String.join("|", "fixed-point-v1", systemKey, metricId, sourceSeriesKey,
                windowStart.toString(), windowEnd.toString(), temporality.name(), instrument.name()));
    }

    private static String canonicalTags(Map<String, String> tags) {
        TreeMap<String, String> sorted = new TreeMap<>(Comparator.naturalOrder());
        sorted.putAll(tags);
        return sorted.toString();
    }

    private static String safe(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
