package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Tracks baseline capture, legacy expansion, shadow diff, and cutover for Topic 87 migration. */
@Entity
@Table(name = "obs_access_migration")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsAccessMigration {

    public static final String STATUS_BASELINE_CAPTURED = "BASELINE_CAPTURED";
    public static final String STATUS_EXPANDED = "EXPANDED";
    public static final String STATUS_SHADOW_PASSED = "SHADOW_PASSED";
    public static final String STATUS_SHADOW_FAILED = "SHADOW_FAILED";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_ABANDONED = "ABANDONED";

    @Id
    @Column(name = "batch_id", nullable = false, length = 64)
    private String batchId;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "source_watermark", nullable = false)
    private long sourceWatermark;

    @Column(name = "baseline_digest", length = 128)
    private String baselineDigest;

    @Column(name = "added_count", nullable = false)
    private int addedCount;

    @Column(name = "lost_count", nullable = false)
    private int lostCount;

    @Lob
    @Column(name = "detail_json")
    private String detailJson;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;
}
