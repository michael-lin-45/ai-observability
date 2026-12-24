package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Monotonic revision counters for authorization and rollup policy changes. */
@Entity
@Table(name = "obs_access_revision")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsAccessRevision {

    @Id
    @Column(name = "scope_key", nullable = false, length = 64)
    private String scopeKey;

    @Column(name = "revision", nullable = false)
    private long revision;

    @Column(name = "catalog_version", length = 64)
    private String catalogVersion;

    @Column(name = "rollup_revision", nullable = false)
    private long rollupRevision;

    @Column(name = "updated_by", length = 64)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
