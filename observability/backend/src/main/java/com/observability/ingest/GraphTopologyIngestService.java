package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.security.IngestServicePrincipal;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

@Service
@org.springframework.context.annotation.Import(IngestMutationCoordinator.class)
public class GraphTopologyIngestService {

    static final Set<String> SOURCES = Set.of("static_api", "workflow_snapshot");

    private final GraphTopologyRepository repository;
    private final SystemDirectory directory;
    private final ObjectMapper objectMapper;
    private final IngestMutationCoordinator coordinator;

    public GraphTopologyIngestService(GraphTopologyRepository repository,
                                      SystemDirectory directory,
                                      ObjectMapper objectMapper) {
        this(repository, directory, objectMapper, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GraphTopologyIngestService(GraphTopologyRepository repository, SystemDirectory directory,
                                      ObjectMapper objectMapper, IngestMutationCoordinator coordinator) {
        this.repository = repository;
        this.directory = directory;
        this.objectMapper = objectMapper;
        this.coordinator = coordinator;
    }

    public record Result(long revision, String contentHash, boolean created) {
    }

    public Result publish(IngestServicePrincipal principal,
                          String systemKey,
                          String graphId,
                          String source,
                          String difyWorkflowVersion,
                          JsonNode definition) {
        IngestSystemGuard.requireAllowed(principal, systemKey, directory);
        if (graphId == null || graphId.isBlank() || source == null || !SOURCES.contains(source)) {
            throw new GraphIngestRejected(400, "GRAPH_TOPOLOGY_INVALID");
        }
        if (GraphIdentitySafety.isUnsafeIdentifier(graphId) || GraphIdentitySafety.hasUnsafeDefinition(definition)) {
            throw new GraphIngestRejected(422, "GRAPH_IDENTIFIER_SENSITIVE");
        }
        requireDefinition(definition);
        String canonical = CanonicalJson.canonicalize(definition);
        String hash = CanonicalJson.sha256Hex(canonical);
        if (coordinator != null) {
            return coordinator.execute("topology", systemKey, graphId,
                    () -> publishLocked(systemKey, graphId, source, difyWorkflowVersion, definition, hash));
        }
        return publishLocked(systemKey, graphId, source, difyWorkflowVersion, definition, hash);
    }

    private Result publishLocked(String systemKey, String graphId, String source, String difyWorkflowVersion,
                                 JsonNode definition, String hash) {
        return repository.findBySystemKeyAndGraphIdAndContentHash(systemKey, graphId, hash)
                .map(existing -> new Result(existing.getRevision(), hash, false))
                .orElseGet(() -> insert(systemKey, graphId, source, difyWorkflowVersion, definition, hash));
    }

    private Result insert(String systemKey, String graphId, String source, String difyWorkflowVersion,
                          JsonNode definition, String hash) {
        long next = repository.findFirstBySystemKeyAndGraphIdOrderByRevisionDesc(systemKey, graphId)
                .map(row -> row.getRevision() + 1)
                .orElse(1L);
        GraphTopology row = new GraphTopology();
        row.setSystemKey(systemKey);
        row.setGraphId(graphId);
        row.setTopologySource(source);
        row.setDefinitionJson(definition.toString());
        row.setRevision(next);
        row.setCapturedAt(Instant.now());
        row.setContentHash(hash);
        row.setDifyWorkflowVersion(difyWorkflowVersion);
        repository.saveAndFlush(row);
        return new Result(next, hash, true);
    }

    private void requireDefinition(JsonNode definition) {
        if (definition == null || !definition.isObject()) {
            throw new GraphIngestRejected(400, "DEFINITION_INVALID");
        }
        JsonNode nodes = definition.get("nodes");
        if (nodes == null || !nodes.isArray() || nodes.isEmpty()) {
            throw new GraphIngestRejected(400, "DEFINITION_INVALID");
        }
        Set<String> ids = new HashSet<>();
        for (JsonNode node : nodes) {
            String id = node.path("id").asText("");
            if (id.isBlank() || !ids.add(id)) {
                throw new GraphIngestRejected(400, "DEFINITION_INVALID");
            }
        }
        JsonNode edges = definition.get("edges");
        if (edges == null || !edges.isArray()) {
            throw new GraphIngestRejected(400, "DEFINITION_INVALID");
        }
        Set<String> handles = new HashSet<>();
        for (JsonNode edge : edges) {
            JsonNode cond = edge.get("cond");
            if (cond == null || !cond.isObject()) {
                continue;
            }
            var names = cond.fieldNames();
            while (names.hasNext()) {
                if (!handles.add(edge.path("from").asText("") + "\n" + names.next())) {
                    throw new GraphIngestRejected(400, "DEFINITION_INVALID");
                }
            }
        }
        try {
            objectMapper.readTree(definition.toString());
        } catch (Exception ex) {
            throw new GraphIngestRejected(400, "DEFINITION_INVALID");
        }
    }
}
