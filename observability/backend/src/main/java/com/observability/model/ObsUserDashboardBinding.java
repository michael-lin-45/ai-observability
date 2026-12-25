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

/** User explicit dashboard template override binding (Topic 87 §3.3, §5.1). */
@Entity
@Table(name = "obs_user_dashboard_binding")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsUserDashboardBinding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, unique = true)
    private Long userId;

    @Column(name = "template_id", nullable = false)
    private Long templateId;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "updated_by", length = 64)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
