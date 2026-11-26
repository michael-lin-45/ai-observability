package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.time.Instant;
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

    private static final String CORE = "{\"schema_version\":\"1\",\"graph_id\":\"bank.test\","
            + "\"nodes\":[{\"id\":\"start\"},{\"id\":\"left\"},{\"id\":\"right\"},{\"id\":\"end\"}]}";
    private GraphRunBinding finalCore(int count) throws Exception {
        var b = binding(); b.setSystemKey("mobile-bank-jiuwen-java"); b.setGraphId("bank.test");
        b.setContentHash(CanonicalJson.sha256Hex(CanonicalJson.canonicalize(mapper.readTree(CORE))));
        b.setFinishedAt(Instant.parse("2026-11-26T12:33:55Z")); b.setTotalSteps(count); return b;
    }
    private GraphRunExecution coreRow(String id, String node, String predecessor, Integer index) {
        var r = row(id, node, predecessor, index); r.setSystemKey("mobile-bank-jiuwen-java"); return r;
    }
    private List<GraphRunExecution> selectedBranch() {
        return List.of(coreRow("e0", "start", null, 0), coreRow("e1", "left", "start", 1),
                coreRow("e2", "end", "left", 2));
    }
    private com.observability.dto.BusinessRunVO core(GraphRunBinding binding, String definition,
            List<GraphRunExecution> rows, ObjectMapper objectMapper) {
        return BusinessRunAssembler.external(binding, definition, rows, objectMapper, "workflow_snapshot");
    }
    @Test void sealedCoreUsesActualExecutionCountAndMarksOnlyUnselectedBranchNotExecuted() throws Exception {
        var run = core(finalCore(3), CORE, selectedBranch(), mapper);
        assertThat(run.executionListComplete()).isTrue();
        assertThat(run.nodes()).filteredOn(n -> n.nodeId().equals("right"))
                .singleElement().extracting(n -> n.state()).isEqualTo("NOT_EXECUTED");
        assertThat(run.edges()).extracting(e -> e.from()+":"+e.to()).containsExactly("start:left", "left:end");
    }
    @Test void missingFinalOrDeclaredEntryRemainsUnknownEvenWhenAllDefinitionNodesAreObserved() throws Exception {
        var b = finalCore(3); b.setFinishedAt(null);
        assertThat(core(b, CORE, selectedBranch(), mapper).executionListComplete()).isFalse();
        b = finalCore(3); b.setTotalSteps(null);
        assertThat(core(b, CORE, selectedBranch(), mapper).executionListComplete()).isFalse();
        assertThat(core(finalCore(4), CORE, selectedBranch(), mapper).executionListComplete()).isFalse();
    }
    @Test void repeatedCoreNodeCountsActualDistinctExecutionsAndDoesNotRequireDistinctStepIndexes() throws Exception {
        var rows = List.of(coreRow("e0", "start", null, 0), coreRow("e1", "left", "start", 1),
                coreRow("e2", "left", "left", 1), coreRow("e3", "end", "left", 2));
        assertThat(core(finalCore(4), CORE, rows, mapper).executionListComplete()).isTrue();
    }
    @Test void duplicateIdentityAndCrossRunOrSystemCannotCompleteLocalRun() throws Exception {
        assertThat(core(finalCore(2), CORE,
                List.of(coreRow("same", "start", null, 0), coreRow("same", "left", "start", 1)), mapper)
                .executionListComplete()).isFalse();
        var foreign = coreRow("e1", "left", "start", 1); foreign.setRunId("another-run");
        assertThat(core(finalCore(2), CORE,
                List.of(coreRow("e0", "start", null, 0), foreign), mapper).executionListComplete()).isFalse();
        foreign.setRunId("run-a"); foreign.setSystemKey("other-system");
        assertThat(core(finalCore(2), CORE,
                List.of(coreRow("e0", "start", null, 0), foreign), mapper).executionListComplete()).isFalse();
    }
    @Test void difyAndUnboundDefinitionKeepCompletenessGateClosed() throws Exception {
        var b = finalCore(3); b.setSystemKey("dify-demo");
        assertThat(core(b, CORE, selectedBranch(), mapper).executionListComplete()).isFalse();
        b = finalCore(3); b.setContentHash("wrong-hash");
        assertThat(core(b, CORE, selectedBranch(), mapper).executionListComplete()).isFalse();
        b = finalCore(3); b.setGraphId("another-graph");
        assertThat(core(b, CORE, selectedBranch(), mapper).executionListComplete()).isFalse();
    }
    @Test void emptyOrInvalidFinalCannotDeclareAllNodesUnexecuted() throws Exception {
        assertThat(core(finalCore(0), CORE, List.of(), mapper).executionListComplete()).isFalse();
        assertThat(core(finalCore(-1), CORE, List.of(), mapper).executionListComplete()).isFalse();
        assertThat(core(finalCore(1), CORE,
                List.of(coreRow("e0", "unknown-node", null, 0)), mapper).executionListComplete()).isFalse();
    }
    @Test void sameSystemStaticSourceOrMissingSourceCannotAssertCompleteness() throws Exception {
        assertThat(BusinessRunAssembler.external(finalCore(3), CORE, selectedBranch(), mapper, "static_api")
                .executionListComplete()).isFalse();
        assertThat(BusinessRunAssembler.external(finalCore(3), CORE, selectedBranch(), mapper)
                .executionListComplete()).isFalse();
    }
}
