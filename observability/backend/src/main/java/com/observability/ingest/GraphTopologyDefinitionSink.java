package com.observability.ingest;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Writes oversized graph.definition bodies into graph_topology, keyed by content hash. */
@Component
@org.springframework.context.annotation.Import(IngestMutationCoordinator.class)
public class GraphTopologyDefinitionSink implements GraphDefinitionArchive.Sink {

    private final GraphTopologyRepository repository;
    private final IngestMutationCoordinator coordinator;

    public GraphTopologyDefinitionSink(GraphTopologyRepository repository) {
        this(repository, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GraphTopologyDefinitionSink(GraphTopologyRepository repository, IngestMutationCoordinator coordinator) {
        this.repository = repository;
        this.coordinator = coordinator;
    }

    @PostConstruct
    void register() {
        GraphDefinitionArchive.bind(this);
    }

    @Override
    public void save(String systemKey, String graphId, String definition, String contentHash) {
        if (coordinator == null) saveLocked(systemKey, graphId, definition, contentHash);
        else coordinator.execute("topology", systemKey, graphId, () -> {
            saveLocked(systemKey, graphId, definition, contentHash);
            return null;
        });
    }

    private void saveLocked(String systemKey, String graphId, String definition, String contentHash) {
        if (repository.findBySystemKeyAndGraphIdAndContentHash(systemKey, graphId, contentHash).isPresent()) {
            return;
        }
        long next = repository.findFirstBySystemKeyAndGraphIdOrderByRevisionDesc(systemKey, graphId)
                .map(row -> row.getRevision() + 1)
                .orElse(1L);
        GraphTopology row = new GraphTopology();
        row.setSystemKey(systemKey);
        row.setGraphId(graphId);
        row.setTopologySource("workflow_snapshot");
        row.setDefinitionJson(definition);
        row.setRevision(next);
        row.setCapturedAt(Instant.now());
        row.setContentHash(contentHash);
        repository.saveAndFlush(row);
    }

    @Override
    public String findByHash(String contentHash) {
        return repository.findFirstByContentHash(contentHash)
                .map(GraphTopology::getDefinitionJson)
                .orElse(null);
    }
}
