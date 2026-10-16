package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class BusinessRunExecutionsTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private GraphRunBinding binding() {
        var binding = new GraphRunBinding();
        binding.setSystemKey("native-jiuwen"); binding.setRunId("run-a");
        binding.setRevision(1); binding.setContentHash("hash-a"); return binding;
    }
    private GraphRunExecution row(String id, String node, String predecessor, Integer index) {
        var row = new GraphRunExecution(); row.setSystemKey("native-jiuwen"); row.setRunId("run-a");
        row.setExecutionId(id); row.setNodeId(node); row.setPredecessorNodeId(predecessor); row.setStepIndex(index);
        return row;
    }
    @Test void repeatedNodeKeepsEachExecutionIdentityWithoutClaimingCompleteness() {
        var run = BusinessRunAssembler.external(binding(), "{\"nodes\":[{\"id\":\"loop\"}]}",
                List.of(row("iteration-1", "loop", null, 0), row("iteration-2", "loop", "loop", 1)), mapper);
        var json = mapper.valueToTree(run);
        assertThat(json.path("executions").size()).isEqualTo(2);
        assertThat(json.at("/executions/0/executionId").asText()).isEqualTo("iteration-1");
        assertThat(json.at("/executions/1/executionId").asText()).isEqualTo("iteration-2");
        assertThat(json.at("/executions/1/nodeId").asText()).isEqualTo("loop");
        assertThat(json.at("/executions/1/predecessorNodeId").asText()).isEqualTo("loop");
        assertThat(json.at("/executions/1/stepIndex").asInt()).isEqualTo(1);
        assertThat(run.executionListComplete()).isFalse();
        assertThat(run.nodes()).hasSize(1);
        assertThat(run.edges()).singleElement().satisfies(edge -> {
            assertThat(edge.from()).isEqualTo("loop"); assertThat(edge.to()).isEqualTo("loop");
            assertThat(edge.evidenceIds()).containsExactly("iteration-2");
        });
    }
    @Test void equalIndexBranchesKeepOnlyDeclaredPredecessorsNotSiblingOrder() {
        var run = BusinessRunAssembler.external(binding(), "{\"nodes\":[]}",
                List.of(row("start", "a", null, 0), row("left", "b", "a", 1),
                        row("right", "c", "a", 1)), mapper);
        var json = mapper.valueToTree(run);
        assertThat(json.path("executions").size()).isEqualTo(3);
        assertThat(json.at("/executions/1/stepIndex").asInt()).isEqualTo(1);
        assertThat(json.at("/executions/2/stepIndex").asInt()).isEqualTo(1);
        assertThat(run.edges()).extracting(edge -> edge.from() + ":" + edge.to()).containsExactly("a:b", "a:c");
        assertThat(run.executionListComplete()).isFalse();
    }
}
