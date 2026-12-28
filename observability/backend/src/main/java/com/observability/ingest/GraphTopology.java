package com.observability.ingest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(name = "graph_topology",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_graph_topology_revision",
                columnNames = {"system_key", "graph_id", "revision"}))
public class GraphTopology {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "graph_id", nullable = false, length = 128)
    private String graphId;

    @Column(name = "topology_source", nullable = false, length = 32)
    private String topologySource;

    @Lob
    @Column(name = "definition_json", nullable = false)
    private String definitionJson;

    @Column(nullable = false)
    private long revision;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Column(name = "dify_workflow_version", length = 64)
    private String difyWorkflowVersion;

    @Lob
    @Column(name = "dify_node_types_json")
    private String difyNodeTypesJson;

    public Long getId() { return id; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getGraphId() { return graphId; }
    public void setGraphId(String graphId) { this.graphId = graphId; }
    public String getTopologySource() { return topologySource; }
    public void setTopologySource(String topologySource) { this.topologySource = topologySource; }
    public String getDefinitionJson() { return definitionJson; }
    public void setDefinitionJson(String definitionJson) { this.definitionJson = definitionJson; }
    public long getRevision() { return revision; }
    public void setRevision(long revision) { this.revision = revision; }
    public Instant getCapturedAt() { return capturedAt; }
    public void setCapturedAt(Instant capturedAt) { this.capturedAt = capturedAt; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getDifyWorkflowVersion() { return difyWorkflowVersion; }
    public void setDifyWorkflowVersion(String difyWorkflowVersion) { this.difyWorkflowVersion = difyWorkflowVersion; }
    public String getDifyNodeTypesJson() { return difyNodeTypesJson; }
    public void setDifyNodeTypesJson(String difyNodeTypesJson) { this.difyNodeTypesJson = difyNodeTypesJson; }
}
