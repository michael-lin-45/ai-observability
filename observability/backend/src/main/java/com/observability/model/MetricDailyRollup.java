package com.observability.model;

import com.observability.metrics.MetricDataStatus;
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

/**
 * Closed-day (UTC) pre-aggregated rollup of {@link MetricFact} rows.
 *
 * <p>Stores exact daily count, sum, and merged histogram bucket counts so percentiles (P50/P95/P99)
 * are computed from true merged distributions rather than averaging sub-window percentiles.
 * Only closed historical days (T-1 and earlier) are rolled up; the open current day (T0) is always
 * queried live from {@code metric_fact}.</p>
 */
@Entity
@Table(name = "metric_daily_rollup",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_metric_daily_rollup_key",
                columnNames = {"rollup_key"}),
        indexes = {
                @Index(name = "idx_metric_daily_rollup_query", columnList = "metric_id,system_key,day_end")
        })
public class MetricDailyRollup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "rollup_key", nullable = false, length = 64)
    private String rollupKey;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "metric_id", nullable = false, length = 32)
    private String metricId;

    @Column(name = "canonical_name", nullable = false, length = 192)
    private String canonicalName;

    @Column(name = "day_start", nullable = false)
    private Instant dayStart;

    @Column(name = "day_end", nullable = false)
    private Instant dayEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "instrument_type", nullable = false, length = 32)
    private MetricInstrument instrument;

    @Lob
    @Column(name = "tags_json")
    private String tagsJson;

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
    @Column(nullable = false, length = 32)
    private MetricDataStatus status;

    @Column(name = "latest_observed_at", nullable = false)
    private Instant latestObservedAt;

    @Column(name = "rolled_up_at", nullable = false)
    private Instant rolledUpAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getRollupKey() { return rollupKey; }
    public void setRollupKey(String rollupKey) { this.rollupKey = rollupKey; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getMetricId() { return metricId; }
    public void setMetricId(String metricId) { this.metricId = metricId; }
    public String getCanonicalName() { return canonicalName; }
    public void setCanonicalName(String canonicalName) { this.canonicalName = canonicalName; }
    public Instant getDayStart() { return dayStart; }
    public void setDayStart(Instant dayStart) { this.dayStart = dayStart; }
    public Instant getDayEnd() { return dayEnd; }
    public void setDayEnd(Instant dayEnd) { this.dayEnd = dayEnd; }
    public MetricInstrument getInstrument() { return instrument; }
    public void setInstrument(MetricInstrument instrument) { this.instrument = instrument; }
    public String getTagsJson() { return tagsJson; }
    public void setTagsJson(String tagsJson) { this.tagsJson = tagsJson; }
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
    public MetricDataStatus getStatus() { return status; }
    public void setStatus(MetricDataStatus status) { this.status = status; }
    public Instant getLatestObservedAt() { return latestObservedAt; }
    public void setLatestObservedAt(Instant latestObservedAt) { this.latestObservedAt = latestObservedAt; }
    public Instant getRolledUpAt() { return rolledUpAt; }
    public void setRolledUpAt(Instant rolledUpAt) { this.rolledUpAt = rolledUpAt; }
}
