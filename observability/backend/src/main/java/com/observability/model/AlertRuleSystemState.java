package com.observability.model;

import com.observability.metrics.MetricDataStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Latest evaluation and pending for-duration anchor for one rule and registered system. */
@Entity
@Table(name = "alert_rule_system_states", uniqueConstraints =
        @UniqueConstraint(name = "uk_alert_rule_system_state", columnNames = {"rule_id", "system_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AlertRuleSystemState {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "rule_id", nullable = false)
    private Long ruleId;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "rule_version", nullable = false)
    private int ruleVersion;

    @Column(name = "breach_started_at")
    private Instant breachStartedAt;

    @Column(name = "current_value")
    private Double currentValue;

    @Enumerated(EnumType.STRING)
    @Column(name = "data_source_status", nullable = false, length = 32)
    private MetricDataStatus dataSourceStatus = MetricDataStatus.UNAVAILABLE;

    @Column(name = "last_evaluated_at")
    private Instant lastEvaluatedAt;

    @Column(name = "active_fingerprint", length = 64)
    private String activeFingerprint;

    public AlertRuleSystemState(Long ruleId, String systemKey) {
        this.ruleId = ruleId;
        this.systemKey = systemKey;
    }

    public void recordEvaluation(int version, MetricDataStatus status, Double freshValue, Instant evaluatedAt,
                                 Instant breachAnchor, String eventFingerprint) {
        if (freshValue != null || ruleVersion != version) {
            currentValue = freshValue;
        }
        ruleVersion = version;
        dataSourceStatus = status;
        lastEvaluatedAt = evaluatedAt;
        breachStartedAt = breachAnchor;
        activeFingerprint = eventFingerprint;
    }
}
