package com.observability.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.observability.ingest.GraphRunMerge.ExecutionRow;
import com.observability.ingest.GraphRunMerge.RunFields;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class GraphRunMergeTest {

    private static final Instant FINISHED = Instant.parse("2026-01-01T00:00:00.123456Z");
    private static final RunFields ESTABLISHED =
            new RunFields("graph-a", "hash-a", "version-a", FINISHED, 3, "succeeded");

    @Test
    void rejectsEachChangedRunField() {
        assertRunConflict("graph id conflict",
                new RunFields("graph-b", "hash-a", "version-a", FINISHED, 3, "succeeded"));
        assertRunConflict("content hash already bound",
                new RunFields("graph-a", "hash-b", "version-a", FINISHED, 3, "succeeded"));
        assertRunConflict("workflow version conflict",
                new RunFields("graph-a", "hash-a", "version-b", FINISHED, 3, "succeeded"));
        assertRunConflict("finish time conflict",
                new RunFields("graph-a", "hash-a", "version-a", FINISHED.plusNanos(1000), 3, "succeeded"));
        assertRunConflict("total steps conflict",
                new RunFields("graph-a", "hash-a", "version-a", FINISHED, 6, "succeeded"));
        assertRunConflict("source status conflict",
                new RunFields("graph-a", "hash-a", "version-a", FINISHED, 3, "partial-succeeded"));
    }

    @Test
    void acceptsMicrosecondEquivalentAndUnknownOptionalFields() {
        RunFields sameTime = new RunFields("graph-a", "hash-a", "version-a",
                Instant.parse("2026-01-01T09:00:00.123456999+09:00"), 3, "succeeded");
        RunFields unknown = new RunFields("graph-a", "hash-a", null, null, null, null);

        GraphRunMerge.requireCompatible(ESTABLISHED, sameTime);
        GraphRunMerge.requireCompatible(ESTABLISHED, unknown);
        GraphRunMerge.requireCompatible(unknown, ESTABLISHED);
        GraphRunMerge.requireCompatible(null, ESTABLISHED);
    }

    @Test
    void rejectsConflictingExecutionFieldsIncludingOmissionOfKnownIndex() {
        var stored = new ExecutionRow("execution-a", "node-a", "parent-a", 1);

        assertExecutionConflict(stored, new ExecutionRow("execution-a", "node-b", "parent-a", 1), "node id conflict");
        assertExecutionConflict(stored, new ExecutionRow("execution-a", "node-a", "parent-a", 2), "step index conflict");
        assertExecutionConflict(stored, new ExecutionRow("execution-a", "node-a", "parent-a", null), "step index conflict");
        assertExecutionConflict(stored, new ExecutionRow("execution-a", "node-a", "parent-b", 1), "predecessor conflict");
    }

    @Test
    void duplicateExecutionInFirstBatchUsesTheSameConflictRules() {
        assertThatThrownBy(() -> GraphRunMerge.merge(null, List.of(), "hash", List.of(
                new ExecutionRow("execution-a", "node-a", null, 1),
                new ExecutionRow("execution-a", "node-b", null, 1))))
                .isInstanceOf(GraphRunMerge.Conflict.class)
                .hasMessage("node id conflict");
    }

    @Test
    void onlyFillsMissingParentAndPreservesOmittedExecutions() {
        var unbound = new ExecutionRow("execution-a", "node-a", " ", null);
        var omitted = new ExecutionRow("execution-b", "node-b", null, 2);
        var added = new ExecutionRow("execution-c", "node-c", null, 3);
        var filled = new ExecutionRow("execution-a", "node-a", "parent-a", null);

        var merged = GraphRunMerge.merge("hash", List.of(unbound, omitted), "hash", List.of(filled, added));
        assertThat(merged).containsExactly(filled, omitted, added);
        assertThat(GraphRunMerge.merge("hash", merged, "hash", List.of(unbound))).isEqualTo(merged);
    }

    private static void assertRunConflict(String message, RunFields incoming) {
        assertThatThrownBy(() -> GraphRunMerge.requireCompatible(ESTABLISHED, incoming))
                .isInstanceOf(GraphRunMerge.Conflict.class)
                .hasMessage(message);
    }

    private static void assertExecutionConflict(ExecutionRow stored, ExecutionRow incoming, String message) {
        assertThatThrownBy(() -> GraphRunMerge.merge("hash", List.of(stored), "hash", List.of(incoming)))
                .isInstanceOf(GraphRunMerge.Conflict.class)
                .hasMessage(message);
    }
}
