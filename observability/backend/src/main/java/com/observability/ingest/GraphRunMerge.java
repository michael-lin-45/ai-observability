package com.observability.ingest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Same-run execution rows merge. Omitted ids stay. A null predecessor may be
 * filled later. A conflicting predecessor rejects the whole submit.
 */
public final class GraphRunMerge {

    private GraphRunMerge() {
    }

    public record ExecutionRow(String executionId, String nodeId, String predecessorNodeId, Integer index) {
    }

    public static final class Conflict extends RuntimeException {
        public Conflict(String message) {
            super(message);
        }
    }

    public static List<ExecutionRow> merge(String existingHash,
                                            List<ExecutionRow> existing,
                                            String incomingHash,
                                            List<ExecutionRow> incoming) {
        if (existingHash != null && incomingHash != null && !existingHash.equals(incomingHash)) {
            throw new Conflict("content hash already bound");
        }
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
                String storedPredecessor = blankToNull(stored.predecessorNodeId());
                String incomingPredecessor = blankToNull(row.predecessorNodeId());
                if (storedPredecessor == null && incomingPredecessor != null) {
                    rows.put(row.executionId(), new ExecutionRow(
                            stored.executionId(), stored.nodeId(), incomingPredecessor, stored.index()));
                } else if (storedPredecessor != null && incomingPredecessor != null
                        && !storedPredecessor.equals(incomingPredecessor)) {
                    throw new Conflict("predecessor conflict");
                }
            }
        }
        return List.copyOf(new ArrayList<>(rows.values()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
