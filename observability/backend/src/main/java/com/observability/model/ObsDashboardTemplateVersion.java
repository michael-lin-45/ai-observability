package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Immutable published snapshot of a dashboard template (Topic 87 §3.3). */
@Entity
@Table(name = "obs_dashboard_template_version")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsDashboardTemplateVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "template_id", nullable = false)
    private Long templateId;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Lob
    @Column(name = "payload_json", nullable = false)
    private String payloadJson;

    @Column(name = "catalog_version", length = 64)
    private String catalogVersion;

    @Column(name = "capability_signature", length = 128)
    private String capabilitySignature;

    @Lob
    @Column(name = "preview_summary_json")
    private String previewSummaryJson;

    @Column(name = "published_by", length = 64)
    private String publishedBy;

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt;
}
