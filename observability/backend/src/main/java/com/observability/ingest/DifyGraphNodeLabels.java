package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Fixed labels for the verified Dify node types. Numbering follows the archived node order. */
public final class DifyGraphNodeLabels {
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("start", "Start"), Map.entry("end", "End"), Map.entry("answer", "Answer"),
            Map.entry("llm", "LLM"), Map.entry("knowledge-retrieval", "Knowledge Retrieval"),
            Map.entry("if-else", "If / Else"), Map.entry("condition", "Condition"), Map.entry("code", "Code"),
            Map.entry("template-transform", "Template"), Map.entry("question-classifier", "Question Classifier"),
            Map.entry("http-request", "HTTP Request"), Map.entry("tool", "Tool"), Map.entry("datasource", "Data Source"),
            Map.entry("variable-aggregator", "Variable Aggregator"), Map.entry("variable-assigner", "Variable Aggregator"),
            Map.entry("assigner", "Variable Assigner"), Map.entry("loop", "Loop"), Map.entry("loop-start", "Loop Start"),
            Map.entry("loop-end", "Loop End"), Map.entry("iteration", "Iteration"),
            Map.entry("iteration-start", "Iteration Start"), Map.entry("parameter-extractor", "Parameter Extractor"),
            Map.entry("document-extractor", "Document Extractor"), Map.entry("list-operator", "List Operator"),
            Map.entry("agent", "Agent"), Map.entry("human-input", "Human Input"), Map.entry("other", "Node"));

    private DifyGraphNodeLabels() {}

    public static Map<String, String> project(JsonNode nodes, JsonNode types) {
        if (types == null || !types.isObject() || types.size() != nodes.size()) {
            throw new GraphIngestRejected(400, "DIFY_NODE_TYPES_INVALID");
        }
        var labels = new LinkedHashMap<String, String>();
        var counts = new HashMap<String, Integer>();
        for (JsonNode node : nodes) {
            String id = node.path("id").asText("");
            JsonNode type = types.path(id);
            String label = LABELS.get(type.asText(""));
            if (label == null || !type.isTextual()) {
                throw new GraphIngestRejected(400, "DIFY_NODE_TYPES_INVALID");
            }
            labels.put(id, label + " " + counts.merge(label, 1, Integer::sum));
        }
        return labels;
    }

    static String validate(JsonNode definition, JsonNode types) {
        var nodes = definition.path("nodes");
        if (!Set.of(2, 3).contains(definition.size())
                || definition.size() == 3 && !definition.path("graphId").isTextual()) {
            throw new GraphIngestRejected(400, "DIFY_DEFINITION_INVALID");
        }
        for (JsonNode node : nodes) {
            if (node.size() != 2 || !node.path("id").isTextual() || !node.path("label").isTextual()
                    || !node.path("id").asText().equals(node.path("label").asText())) {
                throw new GraphIngestRejected(400, "DIFY_DEFINITION_INVALID");
            }
        }
        for (JsonNode edge : definition.path("edges")) {
            if (edge.size() != 2 || !edge.path("from").isTextual()
                    || !(edge.path("to").isTextual() || edge.path("cond").isObject())) {
                throw new GraphIngestRejected(400, "DIFY_DEFINITION_INVALID");
            }
            var branches = edge.path("cond").fields();
            while (branches.hasNext()) {
                var branch = branches.next();
                if (!branch.getValue().isTextual() || GraphIdentitySafety.isUnsafeIdentifier(branch.getKey())
                        || GraphIdentitySafety.isUnsafeIdentifier(branch.getValue().asText())) {
                    throw new GraphIngestRejected(422, "GRAPH_IDENTIFIER_SENSITIVE");
                }
            }
        }
        project(nodes, types);
        return CanonicalJson.canonicalize(types);
    }
}
