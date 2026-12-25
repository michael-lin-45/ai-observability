package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Explicit system scope attached to a role; empty set means zero systems, never wildcard. */
@Entity
@Table(
        name = "obs_role_system_scope",
        indexes = @Index(name = "idx_obs_role_system_scope_role", columnList = "role_id"),
        uniqueConstraints = @UniqueConstraint(
                name = "uk_obs_role_system_scope",
                columnNames = {"role_id", "system_key"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsRoleSystemScope {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "role_id", nullable = false)
    private Long roleId;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "granted_by", length = 64)
    private String grantedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
