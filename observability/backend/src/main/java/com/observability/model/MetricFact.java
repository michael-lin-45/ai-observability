package com.observability.model;

import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricInstrument;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/** Portable authoritative metric fact; no Prometheus-specific representation is stored. */
@Entity
@Table(name = "metric_fact",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_metric_fact_identity",
                columnNames = {"system_key", "fingerprint"}),
        indexes = {
                @Index(name = "idx_metric_fact_query", columnList = "system_key,metric_id,agg_window,window_end"),
                @Index(name = "idx_metric_fact_observed", columnList = "observed_at")
        })
public class MetricFact {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String fingerprint;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "source_series_key", length = 64)
    private String sourceSeriesKey;

    @Column(name = "metric_id", nullable = false, length = 32)
    private String metricId;

    @Column(name = "canonical_name", nullable = false, length = 192)
    private String canonicalName;

    @Column(name = "window_start", nullable = false)
    private Instant windowStart;

    @Column(name = "window_end", nullable = false)
    private Instant windowEnd;

    @Column(name = "agg_window", nullable = false, length = 16)
    private String aggWindow;

    @Column(name = "metric_value")
    private Double value;

    @Column(name = "sample_count")
    private Double sampleCount;

    @Column(name = "sample_sum")
    private Double sampleSum;

    private Double p50;
    private Double p95;
    private Double p99;

    @Lob
    @Column(name = "bucket_counts_json")
    private String bucketCountsJson;

    @Lob
    @Column(name = "explicit_bounds_json")
    private String explicitBoundsJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "instrument_type", nullable = false, length = 32)
    private MetricInstrument instrument;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private MetricAggregationTemporality temporality;

    @Lob
    @Column(name = "tags_json")
    private String tagsJson;

    @Column(nullable = false, length = 32)
    private String source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private MetricDataStatus status;

    @Column(name = "observed_at", nullable = false)
    private Instant observedAt;

    @Column(name = "ingested_at", nullable = false)
    private Instant ingestedAt;

    public MetricFact() {}

    /** Detached query projection. Read-only aggregation needs no persistence-context snapshots. */
    public MetricFact(
            Long id, String fingerprint, String systemKey,
            String sourceSeriesKey, String metricId, String canonicalName,
            Instant windowStart, Instant windowEnd, String aggWindow,
            Double value, Double sampleCount, Double sampleSum,
            Double p50, Double p95, Double p99,
            String bucketCountsJson, String explicitBoundsJson, MetricInstrument instrument,
            MetricAggregationTemporality temporality, String tagsJson, String source,
            MetricDataStatus status, Instant observedAt, Instant ingestedAt) {
        this.id = id;
        this.fingerprint = fingerprint;
        this.systemKey = systemKey;
        this.sourceSeriesKey = sourceSeriesKey;
        this.metricId = metricId;
        this.canonicalName = canonicalName;
        this.windowStart = windowStart;
        this.windowEnd = windowEnd;
        this.aggWindow = aggWindow;
        this.value = value;
        this.sampleCount = sampleCount;
        this.sampleSum = sampleSum;
        this.p50 = p50;
        this.p95 = p95;
        this.p99 = p99;
        this.bucketCountsJson = bucketCountsJson;
        this.explicitBoundsJson = explicitBoundsJson;
        this.instrument = instrument;
        this.temporality = temporality;
        this.tagsJson = tagsJson;
        this.source = source;
        this.status = status;
        this.observedAt = observedAt;
        this.ingestedAt = ingestedAt;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getFingerprint() { return fingerprint; }
    public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getSourceSeriesKey() { return sourceSeriesKey; }
    public void setSourceSeriesKey(String sourceSeriesKey) { this.sourceSeriesKey = sourceSeriesKey; }
    public String getMetricId() { return metricId; }
    public void setMetricId(String metricId) { this.metricId = metricId; }
    public String getCanonicalName() { return canonicalName; }
    public void setCanonicalName(String canonicalName) { this.canonicalName = canonicalName; }
    public Instant getWindowStart() { return windowStart; }
    public void setWindowStart(Instant windowStart) { this.windowStart = windowStart; }
    public Instant getWindowEnd() { return windowEnd; }
    public void setWindowEnd(Instant windowEnd) { this.windowEnd = windowEnd; }
    public String getAggWindow() { return aggWindow; }
    public void setAggWindow(String aggWindow) { this.aggWindow = aggWindow; }
    public Double getValue() { return value; }
    public void setValue(Double value) { this.value = value; }
    public Double getSampleCount() { return sampleCount; }
    public void setSampleCount(Double sampleCount) { this.sampleCount = sampleCount; }
    public Double getSampleSum() { return sampleSum; }
    public void setSampleSum(Double sampleSum) { this.sampleSum = sampleSum; }
    public Double getP50() { return p50; }
    public void setP50(Double p50) { this.p50 = p50; }
    public Double getP95() { return p95; }
    public void setP95(Double p95) { this.p95 = p95; }
    public Double getP99() { return p99; }
    public void setP99(Double p99) { this.p99 = p99; }
    public String getBucketCountsJson() { return bucketCountsJson; }
    public void setBucketCountsJson(String bucketCountsJson) { this.bucketCountsJson = bucketCountsJson; }
    public String getExplicitBoundsJson() { return explicitBoundsJson; }
    public void setExplicitBoundsJson(String explicitBoundsJson) { this.explicitBoundsJson = explicitBoundsJson; }
    public MetricInstrument getInstrument() { return instrument; }
    public void setInstrument(MetricInstrument instrument) { this.instrument = instrument; }
    public MetricAggregationTemporality getTemporality() { return temporality; }
    public void setTemporality(MetricAggregationTemporality temporality) { this.temporality = temporality; }
    public String getTagsJson() { return tagsJson; }
    public void setTagsJson(String tagsJson) { this.tagsJson = tagsJson; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public MetricDataStatus getStatus() { return status; }
    public void setStatus(MetricDataStatus status) { this.status = status; }
    public Instant getObservedAt() { return observedAt; }
    public void setObservedAt(Instant observedAt) { this.observedAt = observedAt; }
    public Instant getIngestedAt() { return ingestedAt; }
    public void setIngestedAt(Instant ingestedAt) { this.ingestedAt = ingestedAt; }
}
