package com.observability.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * JPA Entity — 告警规则定义
 * 对应 H2 表 alert_rules
 */
@Entity
@Table(name = "alert_rules")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AlertRule {

    public enum SyncMode { AUTO, LOCKED }

    public enum ThresholdTier {
        WARNING("WARNING"), RISK("CRITICAL");

        private final String severity;

        ThresholdTier(String severity) {
            this.severity = severity;
        }

        public String severity() {
            return severity;
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "rule_name", nullable = false, length = 128)
    private String ruleName;

    @Column(name = "metric_name", length = 128)
    private String metricName;

    /** Stable metric dictionary identity; metricName remains a legacy compatibility field. */
    @Column(name = "metric_id", length = 32)
    private String metricId;

    /** JSON object of governed metric dimensions (never session/trace/customer IDs). */
    @Column(name = "scope_json", length = 1024)
    private String scopeJson;

    /** LAST_VALUE / SUM / COUNT / P50 / P95 / P99. */
    @Column(length = 32)
    private String aggregation;

    @Column(name = "agg_window", length = 16)
    private String window;

    @Column(columnDefinition = "DOUBLE")
    private Double threshold;

    /** GT / GTE / LT / LTE */
    @Column(length = 8)
    private String operator;

    @Column(name = "duration_seconds")
    private Integer durationSeconds;

    /** CRITICAL / WARNING / INFO */
    @Column(length = 16)
    private String severity;

    @Column(columnDefinition = "BOOLEAN DEFAULT TRUE")
    private Boolean enabled;

    /** JSON数组: ["email","dingtalk","feishu"] */
    @Column(name = "notify_channels", length = 256)
    private String notifyChannels;

    @Column(name = "labels_json", length = 1024)
    private String labelsJson;

    @Column(name = "data_source_status", length = 32)
    private String dataSourceStatus;

    @Column(name = "rule_version")
    private Integer version;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    // ===== T-B DDL 增强（§3.2③）=====
    /** 求值周期（秒），默认 30 */
    @Column(name = "evaluation_interval")
    private Integer evaluationInterval;

    /** 最近一次 @Scheduled 求值时间 */
    @Column(name = "last_evaluated_at")
    private Instant lastEvaluatedAt;

    /** 最近一次求值得到的指标当前值 */
    @Column(name = "current_value")
    private Double currentValue;

    /** Persistent pending-state anchor for for_duration across process restarts. */
    @Column(name = "breach_started_at")
    private Instant breachStartedAt;

    /** Rule provenance: CATALOG_SYNC (managed by metric catalog sync) or CUSTOM. */
    @Column(length = 32)
    private String source;

    /** Metric ID managed or overridden from the published metric catalog. */
    @Column(name = "catalog_metric_id", length = 32)
    private String catalogMetricId;

    @Enumerated(EnumType.STRING)
    @Column(name = "sync_mode", length = 16)
    @Builder.Default
    private SyncMode syncMode = SyncMode.AUTO;

    @Enumerated(EnumType.STRING)
    @Column(name = "threshold_tier", length = 16)
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private ThresholdTier thresholdTier;

    @Column(name = "catalog_version", length = 64)
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String catalogVersion;

    @JsonIgnore
    @Column(name = "catalog_operator_at_lock", length = 16)
    private String catalogOperatorAtLock;

    @Transient
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private boolean catalogDrift;

    public boolean usesLockedThreshold() {
        return syncMode == SyncMode.LOCKED;
    }

    public ThresholdTier catalogThresholdTier() {
        if (thresholdTier != null) {
            return thresholdTier;
        }
        return "CRITICAL".equalsIgnoreCase(severity) ? ThresholdTier.RISK : ThresholdTier.WARNING;
    }

    public void resetEvaluationForRuleChange() {
        version = Math.max(1, version == null ? 1 : version) + 1;
        breachStartedAt = null;
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (updatedAt == null) {
            updatedAt = Instant.now();
        }
        if (enabled == null) {
            enabled = true;
        }
        if (durationSeconds == null) {
            durationSeconds = 0;
        }
        if (evaluationInterval == null) {
            evaluationInterval = 30;
        }
        if (aggregation == null || aggregation.isBlank()) {
            aggregation = "LAST_VALUE";
        }
        if (window == null || window.isBlank()) {
            window = "5m";
        }
        if (dataSourceStatus == null || dataSourceStatus.isBlank()) {
            dataSourceStatus = "AVAILABLE";
        }
        if (version == null || version < 1) {
            version = 1;
        }
        if (source == null || source.isBlank()) {
            source = "CUSTOM";
        }
        if (syncMode == null) {
            syncMode = SyncMode.AUTO;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}
