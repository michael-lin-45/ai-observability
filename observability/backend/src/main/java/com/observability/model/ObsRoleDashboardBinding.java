package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Role default dashboard template binding with non-negative priority (Topic 87 §3.3, §5.1). */
@Entity
@Table(name = "obs_role_dashboard_binding")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsRoleDashboardBinding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "role_id", nullable = false, unique = true)
    private Long roleId;

    @Column(name = "template_id", nullable = false)
    private Long templateId;

    @Column(name = "priority", nullable = false)
    @Builder.Default
    private int priority = 0;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "updated_by", length = 64)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
