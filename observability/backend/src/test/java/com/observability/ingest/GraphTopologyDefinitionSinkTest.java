package com.observability.ingest;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GraphTopologyDefinitionSinkTest {

    @Test
    void saveWritesWorkflowSnapshotAndLookupReadsItBackByHash() {
        GraphTopologyRepository repository = mock(GraphTopologyRepository.class);
        when(repository.findBySystemKeyAndGraphIdAndContentHash("java-jiuwen", "g-big", "hash-1"))
                .thenReturn(Optional.empty());
        when(repository.findFirstBySystemKeyAndGraphIdOrderByRevisionDesc("java-jiuwen", "g-big"))
                .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(GraphTopology.class))).thenAnswer(invocation -> invocation.getArgument(0));
        GraphTopology stored = new GraphTopology();
        stored.setDefinitionJson("{\"graphId\":\"g-big\"}");
        when(repository.findFirstByContentHash("hash-1")).thenReturn(Optional.of(stored));

        GraphTopologyDefinitionSink sink = new GraphTopologyDefinitionSink(repository);
        sink.save("java-jiuwen", "g-big", "{\"graphId\":\"g-big\"}", "hash-1");

        org.mockito.ArgumentCaptor<GraphTopology> saved = org.mockito.ArgumentCaptor.forClass(GraphTopology.class);
        verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getSystemKey()).isEqualTo("java-jiuwen");
        assertThat(saved.getValue().getGraphId()).isEqualTo("g-big");
        assertThat(saved.getValue().getTopologySource()).isEqualTo("workflow_snapshot");
        assertThat(saved.getValue().getContentHash()).isEqualTo("hash-1");
        assertThat(saved.getValue().getRevision()).isEqualTo(1L);
        assertThat(sink.findByHash("hash-1")).isEqualTo("{\"graphId\":\"g-big\"}");
    }

    @Test
    void unexpectedUniqueConflictIsPropagatedForRollback() {
        GraphTopologyRepository repository = mock(GraphTopologyRepository.class);
        GraphTopology existing = new GraphTopology();
        existing.setContentHash("hash-1");
        when(repository.findBySystemKeyAndGraphIdAndContentHash("java-jiuwen", "g-big", "hash-1"))
                .thenReturn(Optional.empty(), Optional.of(existing));
        when(repository.findFirstBySystemKeyAndGraphIdOrderByRevisionDesc("java-jiuwen", "g-big"))
                .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(GraphTopology.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new GraphTopologyDefinitionSink(repository)
                .save("java-jiuwen", "g-big", "{\"graphId\":\"g-big\"}", "hash-1"))
                .isInstanceOf(DataIntegrityViolationException.class);

        verify(repository, org.mockito.Mockito.times(1))
                .findBySystemKeyAndGraphIdAndContentHash("java-jiuwen", "g-big", "hash-1");
    }
}
