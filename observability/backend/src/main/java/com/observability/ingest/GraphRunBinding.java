package com.observability.ingest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(name = "graph_run_binding",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_graph_run_binding",
                columnNames = {"system_key", "run_id"}))
public class GraphRunBinding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "graph_id", nullable = false, length = 128)
    private String graphId;

    @Column(name = "run_id", nullable = false, length = 128)
    private String runId;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(nullable = false)
    private long revision;

    @Column(name = "dify_workflow_version", length = 64)
    private String difyWorkflowVersion;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "total_steps")
    private Integer totalSteps;

    @Column(name = "source_status", length = 32)
    private String sourceStatus;

    public String getSourceStatus() { return sourceStatus; }
    public void setSourceStatus(String sourceStatus) { this.sourceStatus = sourceStatus; }

    @Column(name = "dify_tenant", length = 36)
    private String difyTenant;
    @Column(name = "dify_app", length = 36)
    private String difyApp;
    @Column(name = "dify_release", length = 36)
    private String difyRelease;

    public DifySourceDomain sourceDomain() {
        if (difyTenant == null && difyApp == null && difyRelease == null) return null;
        return new DifySourceDomain(difyTenant, difyApp, difyRelease);
    }

    public void bindSourceDomain(DifySourceDomain source) {
        difyTenant = source.tenant();
        difyApp = source.app();
        difyRelease = source.release();
    }

    public Long getId() { return id; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getGraphId() { return graphId; }
    public void setGraphId(String graphId) { this.graphId = graphId; }
    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public long getRevision() { return revision; }
    public void setRevision(long revision) { this.revision = revision; }
    public String getDifyWorkflowVersion() { return difyWorkflowVersion; }
    public void setDifyWorkflowVersion(String difyWorkflowVersion) { this.difyWorkflowVersion = difyWorkflowVersion; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public Integer getTotalSteps() { return totalSteps; }
    public void setTotalSteps(Integer totalSteps) { this.totalSteps = totalSteps; }
}
