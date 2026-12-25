package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Persistent adjudication ledger for historical mixed USER_DIRECT scope pairs (Topic 87 Round 8, Pillar D).
 * Once persisted as OPEN, a record remains OPEN across re-scans, grants, revokes, approvalRef edits,
 * and restarts until explicitly resolved by a live SUPER_ADMIN through the controlled resolution endpoint.
 */
@Entity
@Table(
        name = "obs_access_historical_adjudication",
        indexes = {
                @Index(name = "idx_obs_hist_adj_status", columnList = "status")
        },
        uniqueConstraints = @UniqueConstraint(
                name = "uk_obs_hist_adj_pair",
                columnNames = {"pair_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsAccessHistoricalAdjudication {

    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_RESOLVED_NATIVE_DIRECT = "RESOLVED_NATIVE_DIRECT";
    public static final String STATUS_RESOLVED_RECLASSIFIED_LEGACY_API = "RESOLVED_RECLASSIFIED_LEGACY_API";
    public static final String STATUS_RESOLVED_RETIRED = "RESOLVED_RETIRED";

    public static final String DECISION_CONFIRM_NATIVE_DIRECT = "CONFIRM_NATIVE_DIRECT";
    public static final String DECISION_RECLASSIFY_TO_LEGACY_API_DIRECT = "RECLASSIFY_TO_LEGACY_API_DIRECT";
    public static final String DECISION_RETIRE_PAIR = "RETIRE_PAIR";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "pair_id", nullable = false)
    private Long pairId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "permission_code", nullable = false, length = 64)
    private String permissionCode;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "source_id", nullable = false, length = 128)
    private String sourceId;

    @Column(name = "detected_classification", nullable = false, length = 64)
    private String detectedClassification;

    @Column(name = "detected_reason", nullable = false, length = 128)
    private String detectedReason;

    @Column(name = "evidence_json", columnDefinition = "TEXT")
    private String evidenceJson;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "resolution_note", length = 256)
    private String resolutionNote;

    @Column(name = "resolved_by", length = 64)
    private String resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
