package com.observability.ingest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "graph_run_execution",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_graph_run_execution",
                columnNames = {"system_key", "run_id", "execution_id"}))
public class GraphRunExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "run_id", nullable = false, length = 128)
    private String runId;

    @Column(name = "execution_id", nullable = false, length = 128)
    private String executionId;

    @Column(name = "node_id", nullable = false, length = 128)
    private String nodeId;

    @Column(name = "predecessor_node_id", length = 128)
    private String predecessorNodeId;

    @Column(name = "step_index")
    private Integer stepIndex;

    public Long getId() { return id; }
    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }
    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public String getExecutionId() { return executionId; }
    public void setExecutionId(String executionId) { this.executionId = executionId; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public String getPredecessorNodeId() { return predecessorNodeId; }
    public void setPredecessorNodeId(String predecessorNodeId) { this.predecessorNodeId = predecessorNodeId; }
    public Integer getStepIndex() { return stepIndex; }
    public void setStepIndex(Integer stepIndex) { this.stepIndex = stepIndex; }
}
