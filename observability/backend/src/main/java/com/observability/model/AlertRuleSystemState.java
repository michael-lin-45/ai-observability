package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** The pending for-duration anchor for one rule and registered system. */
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

    public AlertRuleSystemState(Long ruleId, String systemKey) {
        this.ruleId = ruleId;
        this.systemKey = systemKey;
    }

    public void startBreach(int version, Instant startedAt) {
        this.ruleVersion = version;
        this.breachStartedAt = startedAt;
    }
}
