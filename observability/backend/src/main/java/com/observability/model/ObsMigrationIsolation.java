package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Isolation list of one migration run: legacy rows that could not be attributed reliably and wait
 * for human adjudication (design §N.1.2). Re-runs replace the rows of the same migration key so
 * the list always reflects the latest run.
 */
@Entity
@Table(name = "obs_migration_isolation")
public class ObsMigrationIsolation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "migration_key", nullable = false, length = 128)
    private String migrationKey;

    @Column(name = "session_id", nullable = false, length = 128)
    private String sessionId;

    @Column(name = "system_key", length = 64)
    private String systemKey;

    @Column(name = "reason_code", nullable = false, length = 64)
    private String reasonCode;

    @Column(length = 512)
    private String detail;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public String getMigrationKey() { return migrationKey; }
    public void setMigrationKey(String migrationKey) { this.migrationKey = migrationKey; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getReasonCode() { return reasonCode; }
    public void setReasonCode(String reasonCode) { this.reasonCode = reasonCode; }
    public String getDetail() { return detail; }
    public void setDetail(String detail) { this.detail = detail; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
