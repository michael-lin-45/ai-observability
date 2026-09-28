package com.observability.ingest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "obs_system")
public class ObsSystem {

    @Id
    @Column(name = "system_key", length = 64)
    private String systemKey;

    @Column(name = "display_name", nullable = false, length = 128)
    private String displayName;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "mapping_profile", nullable = false, length = 64)
    private String mappingProfile;

    @Column(name = "upstream_system_code", unique = true, length = 64)
    private String upstreamSystemCode;

    @Lob
    @Column(name = "resource_service_names", nullable = false)
    private String resourceServiceNames;

    @Column(name = "deployment_environment", length = 64)
    private String deploymentEnvironment;

    @Column(name = "default_catalog_version", length = 32)
    private String defaultCatalogVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getMappingProfile() { return mappingProfile; }
    public void setMappingProfile(String mappingProfile) { this.mappingProfile = mappingProfile; }
    public String getUpstreamSystemCode() { return upstreamSystemCode; }
    public void setUpstreamSystemCode(String upstreamSystemCode) { this.upstreamSystemCode = upstreamSystemCode; }
    public String getResourceServiceNames() { return resourceServiceNames; }
    public void setResourceServiceNames(String resourceServiceNames) { this.resourceServiceNames = resourceServiceNames; }
    public String getDeploymentEnvironment() { return deploymentEnvironment; }
    public void setDeploymentEnvironment(String deploymentEnvironment) { this.deploymentEnvironment = deploymentEnvironment; }
    public String getDefaultCatalogVersion() { return defaultCatalogVersion; }
    public void setDefaultCatalogVersion(String defaultCatalogVersion) { this.defaultCatalogVersion = defaultCatalogVersion; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
