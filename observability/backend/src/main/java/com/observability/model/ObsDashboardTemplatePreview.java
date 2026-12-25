package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Persisted template publish preview locked to draft, catalog, capability, and access revisions (D09). */
@Entity
@Table(name = "obs_dashboard_template_preview")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsDashboardTemplatePreview {

    @Id
    @Column(name = "preview_id", nullable = false, length = 64)
    private String previewId;

    @Column(name = "actor_user_id", nullable = false)
    private Long actorUserId;

    @Column(name = "template_id", nullable = false)
    private Long templateId;

    @Column(name = "draft_revision", nullable = false)
    private long draftRevision;

    @Column(name = "catalog_version", length = 64)
    private String catalogVersion;

    @Column(name = "capability_signature", length = 128)
    private String capabilitySignature;

    @Column(name = "access_revision", nullable = false)
    private long accessRevision;

    @Column(name = "payload_hash", nullable = false, length = 128)
    private String payloadHash;

    @Lob
    @Column(name = "summary_json", nullable = false)
    private String summaryJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}
