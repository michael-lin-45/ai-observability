package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.BusinessRunVO;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class BusinessRunAssembler {

    private BusinessRunAssembler() {
    }

    public static BusinessRunVO external(GraphRunBinding binding,
                                         String definitionJson,
                                         List<GraphRunExecution> executions,
                                         ObjectMapper objectMapper) {
        // Older callers have no persisted source provenance and cannot declare completeness.
        return external(binding, definitionJson, executions, objectMapper, null);
    }

    public static BusinessRunVO external(GraphRunBinding binding, String definitionJson,
                                         List<GraphRunExecution> executions, ObjectMapper objectMapper,
                                         String topologySource) {
        return external(binding, definitionJson, executions, objectMapper, topologySource, null);
    }

    public static BusinessRunVO external(GraphRunBinding binding, String definitionJson,
                                         List<GraphRunExecution> executions, ObjectMapper objectMapper,
                                         String topologySource, String definitionSpanId) {
        List<String> defined = nodeIds(definitionJson, objectMapper);
        boolean complete = completeCoreExecutionList(binding, definitionJson, defined, executions, objectMapper, topologySource);
        Set<String> observed = new LinkedHashSet<>();
        List<BusinessRunVO.EdgeState> edges = new ArrayList<>();
        List<BusinessRunVO.ExecutionState> executionStates = new ArrayList<>();
        if (executions != null) {
            for (GraphRunExecution row : executions) {
                executionStates.add(new BusinessRunVO.ExecutionState(
                        row.getExecutionId(), row.getNodeId(), row.getPredecessorNodeId(), row.getStepIndex()));
                if (row.getNodeId() != null && !row.getNodeId().isBlank()) {
                    observed.add(row.getNodeId());
                }
                if (row.getPredecessorNodeId() != null && !row.getPredecessorNodeId().isBlank()) {
                    edges.add(new BusinessRunVO.EdgeState(
                            row.getPredecessorNodeId(),
                            row.getNodeId(),
                            List.of(row.getExecutionId()),
                            "OBSERVED"));
                }
            }
        }
        List<BusinessRunVO.NodeState> nodes = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String nodeId : defined) {
            seen.add(nodeId);
            nodes.add(new BusinessRunVO.NodeState(nodeId,
                    observed.contains(nodeId) ? "OBSERVED" : complete ? "NOT_EXECUTED" : "UNKNOWN"));
        }
        for (String nodeId : observed) {
            if (seen.add(nodeId)) {
                nodes.add(new BusinessRunVO.NodeState(nodeId, "OBSERVED"));
            }
        }
        return new BusinessRunVO(
                binding.getRunId(),
                binding.getSystemKey(),
                new BusinessRunVO.DefinitionRef(definitionSpanId, binding.getRevision(), binding.getContentHash()),
                complete,
                List.copyOf(nodes),
                List.copyOf(edges),
                List.copyOf(executionStates), binding.getSourceStatus(), binding.getTotalSteps());
    }

    /** Only the approved bank Core publisher has the sealed actual-entry-count contract (design 79).
     * Dify's total_steps equivalence remains unverified (design 78), even with matching counts.
     * Completeness says that the delivery list is exhaustive, never that the business succeeded.
     */
    private static boolean completeCoreExecutionList(GraphRunBinding binding, String definitionJson,
            List<String> defined, List<GraphRunExecution> executions, ObjectMapper mapper, String topologySource) {
        if (!"workflow_snapshot".equals(topologySource)
                || !"mobile-bank-jiuwen-java".equals(binding.getSystemKey())
                || binding.getFinishedAt() == null || binding.getTotalSteps() == null
                || binding.getTotalSteps() <= 0 || executions == null || defined.isEmpty()
                || binding.getRevision() <= 0 || binding.getContentHash() == null || mapper == null) {
            return false;
        }
        try {
            JsonNode definition = mapper.readTree(definitionJson);
            if (!"1".equals(definition.path("schema_version").asText())
                    || !definition.path("graph_id").asText("").equals(binding.getGraphId())
                    || definition.has("graphId") && !definition.path("graphId").asText().equals(binding.getGraphId())
                    || !CanonicalJson.sha256Hex(CanonicalJson.canonicalize(definition)).equals(binding.getContentHash())) {
                return false;
            }
        } catch (Exception invalid) {
            return false;
        }
        Set<String> ids = new LinkedHashSet<>();
        for (GraphRunExecution row : executions) {
            if (row == null || !binding.getSystemKey().equals(row.getSystemKey())
                    || !binding.getRunId().equals(row.getRunId()) || row.getExecutionId() == null
                    || row.getExecutionId().isBlank() || !ids.add(row.getExecutionId())
                    || !defined.contains(row.getNodeId())) {
                return false;
            }
        }
        return ids.size() == binding.getTotalSteps();
    }

    private static List<String> nodeIds(String definitionJson, ObjectMapper objectMapper) {
        if (definitionJson == null || definitionJson.isBlank() || objectMapper == null) {
            return List.of();
        }
        try {
            JsonNode nodes = objectMapper.readTree(definitionJson).path("nodes");
            if (!nodes.isArray()) {
                return List.of();
            }
            List<String> ids = new ArrayList<>();
            for (JsonNode node : nodes) {
                String id = node.path("id").asText("");
                if (!id.isBlank()) {
                    ids.add(id);
                }
            }
            return ids;
        } catch (Exception ex) {
            return List.of();
        }
    }
}
