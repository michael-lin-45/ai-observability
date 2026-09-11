package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "metric_catalog_entry",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_metric_catalog_entry", columnNames = {"version_id", "metric_id"}),
        indexes = @Index(
                name = "idx_metric_catalog_entry_filter",
                columnList = "version_id,dimension,implementation_status,business_priority"))
public class MetricCatalogEntryRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "metric_id", nullable = false, length = 32)
    private String metricId;

    @Column(nullable = false, length = 8)
    private String dimension;

    @Column(name = "sub_dimension", length = 128)
    private String subDimension;

    @Column(name = "data_source", length = 256)
    private String dataSource;

    @Column(name = "implementation_method", length = 256)
    private String implementationMethod;

    @Column(length = 256)
    private String collection;

    @Column(name = "business_priority", nullable = false, length = 16)
    private String businessPriority;

    @Column(name = "implementation_priority", nullable = false, length = 16)
    private String implementationPriority;

    @Column(name = "implementation_status", nullable = false, length = 32)
    private String implementationStatus;

    @Column(name = "display_name", nullable = false, length = 256)
    private String displayName;

    @Lob
    @Column(name = "payload_json", nullable = false)
    private String payloadJson;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getVersionId() { return versionId; }
    public void setVersionId(Long versionId) { this.versionId = versionId; }
    public String getMetricId() { return metricId; }
    public void setMetricId(String metricId) { this.metricId = metricId; }
    public String getDimension() { return dimension; }
    public void setDimension(String dimension) { this.dimension = dimension; }
    public String getSubDimension() { return subDimension; }
    public void setSubDimension(String subDimension) { this.subDimension = subDimension; }
    public String getDataSource() { return dataSource; }
    public void setDataSource(String dataSource) { this.dataSource = dataSource; }
    public String getImplementationMethod() { return implementationMethod; }
    public void setImplementationMethod(String implementationMethod) { this.implementationMethod = implementationMethod; }
    public String getCollection() { return collection; }
    public void setCollection(String collection) { this.collection = collection; }
    public String getBusinessPriority() { return businessPriority; }
    public void setBusinessPriority(String businessPriority) { this.businessPriority = businessPriority; }
    public String getImplementationPriority() { return implementationPriority; }
    public void setImplementationPriority(String implementationPriority) { this.implementationPriority = implementationPriority; }
    public String getImplementationStatus() { return implementationStatus; }
    public void setImplementationStatus(String implementationStatus) { this.implementationStatus = implementationStatus; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getPayloadJson() { return payloadJson; }
    public void setPayloadJson(String payloadJson) { this.payloadJson = payloadJson; }
}
