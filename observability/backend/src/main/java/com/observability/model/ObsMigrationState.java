package com.observability.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

/** Durable migration checkpoints; different migrations must use different keys. */
@Entity @Table(name="obs_migration_state")
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class ObsMigrationState {
    @Id @Column(name="migration_key", length=128) private String migrationKey;
    @Column(name="batch_id", nullable=false, length=64) private String batchId;
    @Column(name="cutoff_user_id") private Long cutoffUserId;
    @Column(nullable=false, length=16) private String state;
    @Column(name="started_at") private Instant startedAt;
    @Column(name="completed_at") private Instant completedAt;
    @Column(name="evidence_ref", length=256) private String evidenceRef;
    @Column(name="backup_captured") private Boolean backupCaptured;
    @Column(name="frozen_fact_rows") private Long frozenFactRows;
    @Column(name="frozen_fact_max_id") private Long frozenFactMaxId;
    @Column(name="source_config_hash", length=64) private String sourceConfigHash;
}
