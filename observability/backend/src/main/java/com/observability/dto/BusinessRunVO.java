package com.observability.dto;

import java.util.List;

/** Business-step layer. Parent spans are not edges here. */
public record BusinessRunVO(
        String runId,
        String systemKey,
        DefinitionRef definitionRef,
        boolean executionListComplete,
        List<NodeState> nodes,
        List<EdgeState> edges) {

    public record DefinitionRef(String spanId, Long revision, String contentHash) {
    }

    public record NodeState(String nodeId, String state) {
    }

    public record EdgeState(String from, String to, List<String> evidenceIds, String state) {
    }
}
