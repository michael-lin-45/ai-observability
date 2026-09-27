package com.observability.ingest;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Set;

@Component
public class GraphTopologyStore implements GraphTopologyPort {

    private static final Set<String> SOURCES = Set.of("static_api", "workflow_snapshot");

    private final GraphTopologyRepository repository;

    public GraphTopologyStore(GraphTopologyRepository repository) {
        this.repository = repository;
    }

    @Override
    public void upsert(String systemKey, String graphId, String source, String json) {
        if (systemKey == null || systemKey.isBlank() || graphId == null || graphId.isBlank()) {
            throw new IllegalArgumentException("graph topology requires systemKey and graphId");
        }
        if (source == null || !SOURCES.contains(source)) {
            throw new IllegalArgumentException("topology_source must be static_api or workflow_snapshot");
        }
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("graph definition json is required");
        }
        long next = repository.findFirstBySystemKeyAndGraphIdOrderByRevisionDesc(systemKey, graphId)
                .map(row -> row.getRevision() + 1)
                .orElse(1L);
        GraphTopology row = new GraphTopology();
        row.setSystemKey(systemKey);
        row.setGraphId(graphId);
        row.setTopologySource(source);
        row.setDefinitionJson(json);
        row.setRevision(next);
        row.setCapturedAt(Instant.now());
        repository.save(row);
    }
}
