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
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DifyNativeAdmission difyNativeAdmission;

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
        return publish(principal, systemKey, graphId, source, difyWorkflowVersion, definition, null);
    }

    public Result publish(IngestServicePrincipal principal, String systemKey, String graphId, String source,
                          String difyWorkflowVersion, JsonNode definition, JsonNode difyNodeTypes) {
        IngestSystemGuard.requireAllowed(principal, systemKey, directory);
        if (graphId == null || graphId.isBlank() || source == null || !SOURCES.contains(source)) {
            throw new GraphIngestRejected(400, "GRAPH_TOPOLOGY_INVALID");
        }
        if (GraphIdentitySafety.isUnsafeIdentifier(graphId) || GraphIdentitySafety.hasUnsafeDefinition(definition)) {
            throw new GraphIngestRejected(422, "GRAPH_IDENTIFIER_SENSITIVE");
        }
        requireDefinition(definition);
        String types = null;
        if (difyNodeTypes != null) {
            if (principal.writer() == null || !"workflow_snapshot".equals(source)
                    || difyWorkflowVersion == null || difyWorkflowVersion.isBlank()) {
                throw new GraphIngestRejected(400, "DIFY_NODE_TYPES_INVALID");
            }
            types = DifyGraphNodeLabels.validate(definition, difyNodeTypes);
        }
        String canonical = CanonicalJson.canonicalize(definition);
        String hash = CanonicalJson.sha256Hex(canonical);
        String validatedTypes = types;
        if (coordinator != null) {
            return coordinator.execute("topology", systemKey, graphId,
                    () -> publishLocked(systemKey, graphId, source, difyWorkflowVersion, definition, hash, validatedTypes));
        }
        return publishLocked(systemKey, graphId, source, difyWorkflowVersion, definition, hash, validatedTypes);
    }

    private Result publishLocked(String systemKey, String graphId, String source, String difyWorkflowVersion,
                                 JsonNode definition, String hash, String types) {
        var manifest = difyNativeAdmission == null ? null : difyNativeAdmission.manifestAccess(systemKey);
        if (manifest != null && (!"workflow_snapshot".equals(source)
                || !manifest.allowsGraph(difyWorkflowVersion, graphId, true))) {
            throw new GraphIngestRejected(403, "DIFY_SOURCE_DOMAIN_DENIED");
        }
        GraphTopology existing = repository.findBySystemKeyAndGraphIdAndContentHash(systemKey, graphId, hash)
                .orElse(null);
        if (existing == null) {
            return insert(systemKey, graphId, source, difyWorkflowVersion, definition, hash, types);
        }
        if (types != null) {
            String priorTypes = existing.getDifyNodeTypesJson();
            if (priorTypes != null && !types.equals(priorTypes)) {
                throw new GraphIngestRejected(409, "DIFY_NODE_TYPES_CONFLICT");
            }
            if (priorTypes == null && source.equals(existing.getTopologySource())
                    && difyWorkflowVersion.equals(existing.getDifyWorkflowVersion())) {
                existing.setDifyNodeTypesJson(types);
                repository.saveAndFlush(existing);
            }
        }
        return new Result(existing.getRevision(), hash, false);
    }

    private Result insert(String systemKey, String graphId, String source, String difyWorkflowVersion,
                          JsonNode definition, String hash, String types) {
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
        row.setDifyNodeTypesJson(types);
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
