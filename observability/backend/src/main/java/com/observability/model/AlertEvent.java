package com.observability.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * JPA Entity — 告警事件记录
 * 对应 H2 表 alert_events
 */
@Entity
@Table(name = "alert_events", indexes = {
    @Index(name = "idx_ae_time", columnList = "triggeredAt"),
    @Index(name = "idx_ae_system_time", columnList = "system_key,triggered_at")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AlertEvent {

    public enum ResolveReason {
        METRIC_RECOVERED,
        MANUAL_RESOLVED,
        SLO_DISABLED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "rule_id")
    private Long ruleId;

    @Column(name = "rule_name", length = 128)
    private String ruleName;

    /** Registered system key that produced this alert event. */
    @Column(name = "system_key", length = 64)
    private String systemKey;

    /** One lifecycle fingerprint; unique persistence prevents duplicate FIRING events. */
    @Column(length = 64, unique = true)
    private String fingerprint;

    @Column(name = "metric_id", length = 32)
    private String metricId;

    @Column(name = "rule_version")
    private Integer ruleVersion;

    /** CRITICAL / WARNING / INFO */
    @Column(length = 16)
    private String severity;

    /** FIRING / ACKED / RESOLVED / SUPPRESSED（T-B 状态机扩展） */
    @Column(length = 32)
    private String status;

    @Column(name = "triggered_at")
    private Instant triggeredAt;

    @Column(name = "ack_by", length = 64)
    private String ackBy;

    @Column(name = "ack_at")
    private Instant ackAt;

    @Column(name = "ack_note", length = 512)
    private String ackNote;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "resolve_reason", length = 64)
    private ResolveReason resolveReason;

    @Column(columnDefinition = "TEXT")
    private String message;

    @Column(name = "observed_value")
    private Double observedValue;

    /** Effective rule threshold snapshot at evaluation time. */
    @Column(columnDefinition = "DOUBLE")
    private Double threshold;

    @Column(name = "sample_size")
    private Long sampleSize;

    @Column(name = "evidence_window_start")
    private Instant evidenceWindowStart;

    @Column(name = "evidence_window_end")
    private Instant evidenceWindowEnd;

    @Column(name = "source_status", length = 32)
    private String sourceStatus;

    @Column(name = "evidence_source", length = 64)
    private String evidenceSource;

    // ===== T-B DDL 增强（§3.2③）=====
    /** 通知渠道（来自规则的 notifyChannels 快照） */
    @Column(name = "notified_channels", length = 128)
    private String notifiedChannels;

    /** 通知结果（LogNotifier：LOGGED:... 不真实外发；SUPPRESSED:...） */
    @Column(name = "notify_result", length = 64)
    private String notifyResult;

    /** 抑制计数：抑制窗口内重复触发的累计次数 */
    @Column(name = "suppression_count", columnDefinition = "INT DEFAULT 0")
    private Integer suppressionCount;
}
