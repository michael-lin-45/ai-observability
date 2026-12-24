package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Multi-template cockpit layout definition with draft/published lifecycle (Topic 87 §3.3, §5). */
@Entity
@Table(name = "obs_dashboard_template")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsDashboardTemplate {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PUBLISHED = "PUBLISHED";
    public static final String STATUS_DISABLED = "DISABLED";
    public static final String DEFAULT_CODE = "default";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", nullable = false, unique = true, length = 64)
    private String code;

    @Column(name = "name_zh", nullable = false, length = 128)
    private String nameZh;

    @Column(name = "name_en", nullable = false, length = 128)
    private String nameEn;

    @Column(name = "description_zh", length = 512)
    private String descriptionZh;

    @Column(name = "description_en", length = 512)
    private String descriptionEn;

    @Column(name = "status", nullable = false, length = 16)
    @Builder.Default
    private String status = STATUS_DRAFT;

    @Column(name = "system_default", nullable = false)
    @Builder.Default
    private boolean systemDefault = false;

    @Lob
    @Column(name = "required_capabilities_json")
    private String requiredCapabilitiesJson;

    @Lob
    @Column(name = "draft_payload_json", nullable = false)
    private String draftPayloadJson;

    @Column(name = "draft_revision", nullable = false)
    @Builder.Default
    private long draftRevision = 1L;

    @Column(name = "published_version", nullable = false)
    @Builder.Default
    private int publishedVersion = 0;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_by", length = 64)
    private String createdBy;

    @Column(name = "updated_by", length = 64)
    private String updatedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
