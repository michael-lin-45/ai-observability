package com.observability.ingest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Checks same-run metadata and merges executions without changing established fields.
 */
public final class GraphRunMerge {

    private GraphRunMerge() {
    }

    public record RunFields(String graphId, String contentHash, String difyWorkflowVersion,
                            Instant finishedAt, Integer totalSteps, String sourceStatus) {
    }

    public record ExecutionRow(String executionId, String nodeId, String predecessorNodeId, Integer index) {
    }

    public static final class Conflict extends RuntimeException {
        public Conflict(String message) {
            super(message);
        }
    }

    public static void requireCompatible(RunFields existing, RunFields incoming) {
        if (existing == null) {
            return;
        }
        requireSameKnown(existing.graphId(), incoming.graphId(), "graph id conflict");
        requireSameKnown(existing.contentHash(), incoming.contentHash(), "content hash already bound");
        requireSameKnown(existing.difyWorkflowVersion(), incoming.difyWorkflowVersion(), "workflow version conflict");
        requireSameKnown(atMicros(existing.finishedAt()), atMicros(incoming.finishedAt()), "finish time conflict");
        requireSameKnown(existing.totalSteps(), incoming.totalSteps(), "total steps conflict");
        requireSameKnown(existing.sourceStatus(), incoming.sourceStatus(), "source status conflict");
    }

    public static List<ExecutionRow> merge(String existingHash,
                                            List<ExecutionRow> existing,
                                            String incomingHash,
                                            List<ExecutionRow> incoming) {
        requireSameKnown(existingHash, incomingHash, "content hash already bound");
        Map<String, ExecutionRow> rows = new LinkedHashMap<>();
        if (existing != null) {
            for (ExecutionRow row : existing) {
                rows.put(row.executionId(), row);
            }
        }
        if (incoming != null) {
            for (ExecutionRow row : incoming) {
                ExecutionRow stored = rows.get(row.executionId());
                if (stored == null) {
                    rows.put(row.executionId(), row);
                    continue;
                }
                if (!Objects.equals(stored.nodeId(), row.nodeId())) {
                    throw new Conflict("node id conflict");
                }
                if (!Objects.equals(stored.index(), row.index())) {
                    throw new Conflict("step index conflict");
                }
                String storedPredecessor = blankToNull(stored.predecessorNodeId());
                String incomingPredecessor = blankToNull(row.predecessorNodeId());
                requireSameKnown(storedPredecessor, incomingPredecessor, "predecessor conflict");
                if (storedPredecessor == null && incomingPredecessor != null) {
                    rows.put(row.executionId(), new ExecutionRow(
                            stored.executionId(), stored.nodeId(), incomingPredecessor, stored.index()));
                }
            }
        }
        return List.copyOf(rows.values());
    }

    private static void requireSameKnown(Object existing, Object incoming, String message) {
        if (existing != null && incoming != null && !existing.equals(incoming)) {
            throw new Conflict(message);
        }
    }

    private static Instant atMicros(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
