package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.BusinessRunVO;
import com.observability.security.IngestServicePrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GraphIngestRulesTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void canonicalHashIgnoresKeyOrder() throws Exception {
        var left = objectMapper.readTree("{\"b\":1,\"a\":{\"d\":2,\"c\":3}}");
        var right = objectMapper.readTree("{\"a\":{\"c\":3,\"d\":2},\"b\":1}");
        assertThat(CanonicalJson.canonicalize(left)).isEqualTo(CanonicalJson.canonicalize(right));
        assertThat(CanonicalJson.sha256Hex(CanonicalJson.canonicalize(left))).hasSize(64);
    }

    @Test
    void emptyAllowListRejectsBothWrites() {
        IngestServicePrincipal principal = new IngestServicePrincipal("telemetry-ingest");
        SystemDirectory directory = mock(SystemDirectory.class);
        assertThatThrownBy(() -> IngestSystemGuard.requireAllowed(principal, "dify", directory))
                .isInstanceOf(GraphIngestRejected.class)
                .extracting(ex -> ((GraphIngestRejected) ex).status())
                .isEqualTo(403);
    }

    @Test
    void sameHashReturnsExistingRevision() throws Exception {
        GraphTopologyRepository repository = mock(GraphTopologyRepository.class);
        SystemDirectory directory = directoryOf("dify");
        GraphTopology existing = new GraphTopology();
        existing.setRevision(3);
        when(repository.findBySystemKeyAndGraphIdAndContentHash("dify", "g1", hashOf("{\"edges\":[],\"nodes\":[{\"id\":\"a\"}]}")))
                .thenReturn(Optional.of(existing));
        GraphTopologyIngestService service = new GraphTopologyIngestService(repository, directory, objectMapper);

        GraphTopologyIngestService.Result result = service.publish(
                new IngestServicePrincipal("telemetry-ingest", Set.of("dify")),
                "dify", "g1", "workflow_snapshot", "1",
                objectMapper.readTree("{\"nodes\":[{\"id\":\"a\"}],\"edges\":[]}"));

        assertThat(result.created()).isFalse();
        assertThat(result.revision()).isEqualTo(3);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void topologyRejectsSensitiveGraphAndNodeIdentitiesBeforeRepositoryAccess() throws Exception {
        GraphTopologyRepository repository = mock(GraphTopologyRepository.class);
        GraphTopologyIngestService service = new GraphTopologyIngestService(
                repository, directoryOf("dify"), objectMapper);
        var principal = new IngestServicePrincipal("telemetry-ingest", Set.of("dify"));

        assertThatThrownBy(() -> service.publish(principal, "dify", "13800138000", "static_api", null,
                objectMapper.readTree("{\"nodes\":[{\"id\":\"node-a\"}],\"edges\":[]}")))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex -> {
                    assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE");
                    assertThat(ex.status()).isEqualTo(422);
                });
        assertThatThrownBy(() -> service.publish(principal, "dify", "graph-safe", "static_api", null,
                objectMapper.readTree("{\"nodes\":[{\"id\":\"13800138000\"}],\"edges\":[]}")))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex ->
                        assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE"));
        assertThatThrownBy(() -> service.publish(principal, "dify", "138****8000", "static_api", null,
                objectMapper.readTree("{\"graphId\":\"138****8000\",\"nodes\":[{\"id\":\"node-safe\"}],\"edges\":[]}")))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex ->
                        assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE"));
        assertThatThrownBy(() -> service.publish(principal, "dify", "graph-safe", "static_api", null,
                objectMapper.readTree("{\"graphId\":\"graph-safe\",\"nodes\":[{\"id\":\"node-safe\"}],"
                        + "\"edges\":[{\"from\":\"safe\",\"to\":\"sk-local92fixtureNOTREAL\"}]}")))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex ->
                        assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE"));

        verify(repository, never()).findBySystemKeyAndGraphIdAndContentHash(any(), any(), any());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void graphRunRejectsSensitiveRunExecutionNodeAndPredecessorBeforeRepositoryAccess() {
        GraphTopologyRepository topologies = mock(GraphTopologyRepository.class);
        GraphRunBindingRepository bindings = mock(GraphRunBindingRepository.class);
        GraphRunExecutionRepository executions = mock(GraphRunExecutionRepository.class);
        GraphRunIngestService service = new GraphRunIngestService(
                topologies, bindings, executions, directoryOf("dify"));
        var principal = new IngestServicePrincipal("telemetry-ingest", Set.of("dify"));

        assertThatThrownBy(() -> service.submit(principal, "dify", "graph-safe", "13800138000", "hash",
                null, null, null, List.of()))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex ->
                        assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE"));
        assertThatThrownBy(() -> service.submit(principal, "dify", "138****8000", "run-safe", "hash",
                null, null, null, List.of()))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex ->
                        assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE"));
        assertThatThrownBy(() -> service.submit(principal, "dify", "graph-safe", "run-safe", "hash",
                null, null, null,
                List.of(new GraphRunIngestService.ExecutionInput("exec-safe", "node-safe", "13800138000", 0))))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex ->
                        assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE"));
        assertThatThrownBy(() -> service.submit(principal, "dify", "graph-safe", "run-safe", "hash",
                null, null, null,
                List.of(new GraphRunIngestService.ExecutionInput("sk-local92fixtureNOTREAL", "node-safe", null, 0))))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex ->
                        assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE"));
        assertThatThrownBy(() -> service.submit(principal, "dify", "graph-safe", "run-safe", "hash",
                null, null, null,
                List.of(new GraphRunIngestService.ExecutionInput("exec-safe", "13800138000", null, 0))))
                .isInstanceOfSatisfying(GraphIngestRejected.class, ex ->
                        assertThat(ex.code()).isEqualTo("GRAPH_IDENTIFIER_SENSITIVE"));

        verify(topologies, never()).findBySystemKeyAndGraphIdAndContentHash(any(), any(), any());
        verify(bindings, never()).save(any());
        verify(executions, never()).saveAll(any());
    }

    @Test
    void unexpectedUniqueViolationIsNotSwallowedInsideFailedPersistenceContext() throws Exception {
        GraphTopologyRepository repository = mock(GraphTopologyRepository.class);
        String hash = hashOf("{\"edges\":[],\"nodes\":[{\"id\":\"a\"}]}");
        when(repository.findBySystemKeyAndGraphIdAndContentHash("dify", "g1", hash))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existingRevision(4)));
        when(repository.findFirstBySystemKeyAndGraphIdOrderByRevisionDesc("dify", "g1"))
                .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));
        GraphTopologyIngestService service = new GraphTopologyIngestService(
                repository, directoryOf("dify"), objectMapper);

        assertThatThrownBy(() -> service.publish(
                new IngestServicePrincipal("telemetry-ingest", Set.of("dify")),
                "dify", "g1", "workflow_snapshot", null,
                objectMapper.readTree("{\"nodes\":[{\"id\":\"a\"}],\"edges\":[]}")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void replayKeepsOmittedExecutionAndRejectsPredecessorConflict() {
        var stored = List.of(
                new GraphRunMerge.ExecutionRow("a", "A", null, 0),
                new GraphRunMerge.ExecutionRow("b", "B", "A", 1));
        var replay = GraphRunMerge.merge("hash", stored, "hash", List.of(
                new GraphRunMerge.ExecutionRow("a", "A", "start", 0)));
        assertThat(replay).extracting(GraphRunMerge.ExecutionRow::executionId).containsExactly("a", "b");
        assertThat(replay.get(0).predecessorNodeId()).isEqualTo("start");

        assertThatThrownBy(() -> GraphRunMerge.merge("hash", stored, "other", List.of()))
                .isInstanceOf(GraphRunMerge.Conflict.class);
        assertThatThrownBy(() -> GraphRunMerge.merge("hash", replay, "hash", List.of(
                new GraphRunMerge.ExecutionRow("b", "B", "other", 1))))
                .isInstanceOf(GraphRunMerge.Conflict.class);
    }

    @Test
    void conflictingPredecessorDoesNotDeleteStoredRows() {
        GraphRunExecutionRepository executions = mock(GraphRunExecutionRepository.class);
        GraphRunBindingRepository bindings = mock(GraphRunBindingRepository.class);
        GraphTopologyRepository topologies = mock(GraphTopologyRepository.class);
        GraphTopology topology = new GraphTopology();
        topology.setRevision(1);
        when(topologies.findBySystemKeyAndGraphIdAndContentHash("dify", "g1", "hash"))
                .thenReturn(Optional.of(topology));
        GraphRunBinding binding = new GraphRunBinding();
        binding.setSystemKey("dify");
        binding.setRunId("run-1");
        binding.setGraphId("g1");
        binding.setContentHash("hash");
        binding.setRevision(1);
        when(bindings.findBySystemKeyAndRunId("dify", "run-1")).thenReturn(Optional.of(binding));
        GraphRunExecution stored = new GraphRunExecution();
        stored.setExecutionId("b");
        stored.setNodeId("B");
        stored.setStepIndex(1);
        stored.setPredecessorNodeId("A");
        when(executions.findBySystemKeyAndRunIdOrderByStepIndexAsc("dify", "run-1")).thenReturn(List.of(stored));
        GraphRunIngestService service = new GraphRunIngestService(
                topologies, bindings, executions, directoryOf("dify"));

        assertThatThrownBy(() -> service.submit(
                new IngestServicePrincipal("telemetry-ingest", Set.of("dify")),
                "dify", "g1", "run-1", "hash", null, null, null,
                List.of(new GraphRunIngestService.ExecutionInput("b", "B", "other", 1))))
                .isInstanceOf(GraphIngestRejected.class);
        verify(executions, never()).deleteBySystemKeyAndRunId("dify", "run-1");
    }

    @Test
    void definitionEdgeWithoutPredecessorStaysUnknown() {
        GraphRunBinding binding = new GraphRunBinding();
        binding.setSystemKey("dify");
        binding.setRunId("run-1");
        binding.setRevision(2);
        binding.setContentHash("hash");
        GraphRunExecution row = new GraphRunExecution();
        row.setExecutionId("exec-a");
        row.setNodeId("A");
        BusinessRunVO run = BusinessRunAssembler.external(
                binding,
                "{\"nodes\":[{\"id\":\"A\"},{\"id\":\"B\"}],\"edges\":[{\"from\":\"A\",\"to\":\"B\"}]}",
                List.of(row),
                objectMapper);

        assertThat(run.executionListComplete()).isFalse();
        assertThat(run.nodes()).containsExactly(
                new BusinessRunVO.NodeState("A", "OBSERVED"),
                new BusinessRunVO.NodeState("B", "UNKNOWN"));
        assertThat(run.edges()).isEmpty();
    }

    private String hashOf(String canonical) {
        return CanonicalJson.sha256Hex(canonical);
    }

    private GraphTopology existingRevision(long revision) {
        GraphTopology row = new GraphTopology();
        row.setRevision(revision);
        return row;
    }

    private SystemDirectory directoryOf(String systemKey) {
        SystemDirectory directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(
                new RegisteredSystem(systemKey, "dify", Set.of(), null, "ACTIVE")));
        return directory;
    }
}
