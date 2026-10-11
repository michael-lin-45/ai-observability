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
        List<String> defined = nodeIds(definitionJson, objectMapper);
        Set<String> observed = new LinkedHashSet<>();
        List<BusinessRunVO.EdgeState> edges = new ArrayList<>();
        if (executions != null) {
            for (GraphRunExecution row : executions) {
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
            nodes.add(new BusinessRunVO.NodeState(nodeId, observed.contains(nodeId) ? "OBSERVED" : "UNKNOWN"));
        }
        for (String nodeId : observed) {
            if (seen.add(nodeId)) {
                nodes.add(new BusinessRunVO.NodeState(nodeId, "OBSERVED"));
            }
        }
        return new BusinessRunVO(
                binding.getRunId(),
                binding.getSystemKey(),
                new BusinessRunVO.DefinitionRef(null, binding.getRevision(), binding.getContentHash()),
                false,
                List.copyOf(nodes),
                List.copyOf(edges));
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
