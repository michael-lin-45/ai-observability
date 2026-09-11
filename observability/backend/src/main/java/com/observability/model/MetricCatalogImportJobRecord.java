package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "metric_catalog_import_job")
public class MetricCatalogImportJobRecord {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "file_name", nullable = false, length = 256)
    private String fileName;

    @Column(name = "file_sha256", nullable = false, length = 64)
    private String fileSha256;

    @Column(name = "base_version_id", nullable = false)
    private Long baseVersionId;

    @Column(name = "base_revision", nullable = false)
    private Long baseRevision;

    @Column(nullable = false, length = 16)
    private String status;

    @Lob
    @Column(name = "normalized_payload_json", nullable = false)
    private String normalizedPayloadJson;

    @Lob
    @Column(name = "diff_json", nullable = false)
    private String diffJson;

    @Lob
    @Column(name = "validation_json", nullable = false)
    private String validationJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getFileSha256() { return fileSha256; }
    public void setFileSha256(String fileSha256) { this.fileSha256 = fileSha256; }
    public Long getBaseVersionId() { return baseVersionId; }
    public void setBaseVersionId(Long baseVersionId) { this.baseVersionId = baseVersionId; }
    public Long getBaseRevision() { return baseRevision; }
    public void setBaseRevision(Long baseRevision) { this.baseRevision = baseRevision; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getNormalizedPayloadJson() { return normalizedPayloadJson; }
    public void setNormalizedPayloadJson(String normalizedPayloadJson) { this.normalizedPayloadJson = normalizedPayloadJson; }
    public String getDiffJson() { return diffJson; }
    public void setDiffJson(String diffJson) { this.diffJson = diffJson; }
    public String getValidationJson() { return validationJson; }
    public void setValidationJson(String validationJson) { this.validationJson = validationJson; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
}
