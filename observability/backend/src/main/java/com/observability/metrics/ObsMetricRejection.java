package com.observability.metrics;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(name = "obs_metric_rejection",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_obs_metric_rejection",
                columnNames = {"system_key", "source_metric_name", "reason"}))
public class ObsMetricRejection {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "source_metric_name", nullable = false, length = 192)
    private String sourceMetricName;

    @Column(nullable = false, length = 64)
    private String reason;

    @Column(length = 512)
    private String detail;

    @Column(name = "count_value", nullable = false)
    private long countValue;

    @Column(name = "first_seen_at", nullable = false)
    private Instant firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "sample_hash", length = 64)
    private String sampleHash;

    public Long getId() { return id; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getSourceMetricName() { return sourceMetricName; }
    public void setSourceMetricName(String sourceMetricName) { this.sourceMetricName = sourceMetricName; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getDetail() { return detail; }
    public void setDetail(String detail) { this.detail = detail; }
    public long getCountValue() { return countValue; }
    public void setCountValue(long countValue) { this.countValue = countValue; }
    public Instant getFirstSeenAt() { return firstSeenAt; }
    public void setFirstSeenAt(Instant firstSeenAt) { this.firstSeenAt = firstSeenAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(Instant lastSeenAt) { this.lastSeenAt = lastSeenAt; }
    public String getSampleHash() { return sampleHash; }
    public void setSampleHash(String sampleHash) { this.sampleHash = sampleHash; }
}
