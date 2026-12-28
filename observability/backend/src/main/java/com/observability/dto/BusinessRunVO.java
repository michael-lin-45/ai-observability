package com.observability.dto;

import java.util.List;

/** Business-step layer. Parent spans are not edges here. */
public record BusinessRunVO(
        String runId,
        String systemKey,
        DefinitionRef definitionRef,
        boolean executionListComplete,
        List<NodeState> nodes,
        List<EdgeState> edges,
        List<ExecutionState> executions,
        String sourceStatus,
        Integer totalSteps) {

    public BusinessRunVO(String runId, String systemKey, DefinitionRef definitionRef,
                         boolean executionListComplete, List<NodeState> nodes, List<EdgeState> edges,
                         List<ExecutionState> executions) {
        this(runId, systemKey, definitionRef, executionListComplete, nodes, edges, executions, null, null);
    }

    /** Compatibility for callers that only have node/edge evidence, not an execution list. */
    public BusinessRunVO(String runId, String systemKey, DefinitionRef definitionRef,
                         boolean executionListComplete, List<NodeState> nodes, List<EdgeState> edges) {
        this(runId, systemKey, definitionRef, executionListComplete, nodes, edges, List.of());
    }

    public record DefinitionRef(String spanId, Long revision, String contentHash) {
    }

    public record NodeState(String nodeId, String state) {
    }

    public record EdgeState(String from, String to, List<String> evidenceIds, String state) {
    }

    /** Received execution identities; index is source metadata, never a sibling causal edge. */
    public record ExecutionState(String executionId, String nodeId, String predecessorNodeId, Integer stepIndex) {
    }
}
