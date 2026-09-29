package com.observability.model;

import java.time.Instant;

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

/** One granted system for one account: the server-side truth behind system-scoped queries (design §N.2.1). */
@Entity
@Table(
        name = "obs_user_system_scope",
        indexes = @Index(name = "idx_user_system_scope_user", columnList = "user_id"),
        uniqueConstraints = @UniqueConstraint(
                name = "uk_user_system_scope",
                columnNames = {"user_id", "system_key"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsUserSystemScope {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "granted_by", length = 64)
    private String grantedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
