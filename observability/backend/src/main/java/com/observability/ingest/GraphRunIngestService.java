package com.observability.ingest;

import com.observability.security.IngestServicePrincipal;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@org.springframework.context.annotation.Import(IngestMutationCoordinator.class)
public class GraphRunIngestService {
    private static final java.util.Set<String> SOURCE_TERMINAL_STATUSES =
            java.util.Set.of("succeeded", "partial-succeeded", "failed", "stopped");

    private final GraphTopologyRepository topologies;
    private final GraphRunBindingRepository bindings;
    private final GraphRunExecutionRepository executions;
    private final SystemDirectory directory;
    private final IngestMutationCoordinator coordinator;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DifyNativeAdmission difyNativeAdmission;

    public GraphRunIngestService(GraphTopologyRepository topologies,
                                 GraphRunBindingRepository bindings,
                                 GraphRunExecutionRepository executions,
                                 SystemDirectory directory) {
        this(topologies, bindings, executions, directory, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GraphRunIngestService(GraphTopologyRepository topologies, GraphRunBindingRepository bindings,
                                 GraphRunExecutionRepository executions, SystemDirectory directory,
                                 IngestMutationCoordinator coordinator) {
        this.topologies = topologies;
        this.bindings = bindings;
        this.executions = executions;
        this.directory = directory;
        this.coordinator = coordinator;
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record ExecutionInput(String executionId, String nodeId, String predecessorNodeId, Integer index) {
    }

    public void submit(IngestServicePrincipal principal,
                       String systemKey,
                       String graphId,
                       String runId,
                       String contentHash,
                       String difyWorkflowVersion,
                       Instant finishedAt,
                       Integer totalSteps,
                       List<ExecutionInput> incoming) {
        submit(principal, systemKey, graphId, runId, contentHash, difyWorkflowVersion, finishedAt,
                totalSteps, incoming, null);
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record Snapshot(String systemKey, String graphId, String runId, String contentHash,
                           String difyWorkflowVersion, Instant finishedAt, Integer totalSteps,
                           List<ExecutionInput> executions, String sourceStatus,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                           DifySourceDomain difySource) {}

    public java.util.Optional<Snapshot> lookup(IngestServicePrincipal principal, String systemKey, String runId) {
        if (runId == null || runId.isBlank() || runId.length() > 128) {
            throw new GraphIngestRejected(400, "GRAPH_RUN_INVALID");
        }
        IngestSystemGuard.requireAllowed(principal, systemKey, directory);
        requireSafeIdentities(null, runId, null);
        return coordinator.execute("run", systemKey, runId, () -> {
            IngestSystemGuard.requireAllowed(principal, systemKey, directory);
            return bindings.findBySystemKeyAndRunId(systemKey, runId)
                    .filter(binding -> visibleInManifest(systemKey, binding)).map(binding -> {
                var rows = executions.findBySystemKeyAndRunIdOrderByStepIndexAsc(systemKey, runId).stream()
                        .map(row -> new ExecutionInput(row.getExecutionId(), row.getNodeId(),
                                row.getPredecessorNodeId(), row.getStepIndex())).toList();
                return new Snapshot(systemKey, binding.getGraphId(), runId, binding.getContentHash(),
                        binding.getDifyWorkflowVersion(), binding.getFinishedAt(), binding.getTotalSteps(),
                        rows, binding.getSourceStatus(), binding.sourceDomain());
            });
        });
    }

    private boolean visibleInManifest(String systemKey, GraphRunBinding binding) {
        return difyNativeAdmission == null || !difyNativeAdmission.manifestManaged(systemKey)
                || difyNativeAdmission.allowsGraphSource(systemKey, binding.sourceDomain(),
                        binding.getDifyWorkflowVersion(), binding.getGraphId(), false);
    }

    public void submit(IngestServicePrincipal principal, String systemKey, String graphId, String runId,
                       String contentHash, String difyWorkflowVersion, Instant finishedAt, Integer totalSteps,
                       List<ExecutionInput> incoming, String sourceStatus) {
        submit(principal, systemKey, graphId, runId, contentHash, difyWorkflowVersion,
                finishedAt, totalSteps, incoming, sourceStatus, null);
    }

    public void submit(IngestServicePrincipal principal, String systemKey, String graphId, String runId,
                       String contentHash, String difyWorkflowVersion, Instant finishedAt, Integer totalSteps,
                       List<ExecutionInput> incoming, String sourceStatus, DifySourceDomain difySource) {
        IngestSystemGuard.requireAllowed(principal, systemKey, directory);
        if (difySource != null) {
            if (!"df-agent".equals(principal.writer())
                    || !principal.allowedSystems().equals(java.util.Set.of(systemKey))) {
                throw new GraphIngestRejected(403, "DIFY_SOURCE_WRITER_DENIED");
            }
            if (!difySource.valid() || difyWorkflowVersion == null || difyWorkflowVersion.isBlank()
                    || sourceStatus == null || finishedAt == null || incoming == null || incoming.isEmpty()) {
                throw new GraphIngestRejected(400, "DIFY_SOURCE_INVALID");
            }
        }
        if (sourceStatus != null && !SOURCE_TERMINAL_STATUSES.contains(sourceStatus)) {
            throw new GraphIngestRejected(400, "GRAPH_SOURCE_STATUS_INVALID");
        }
        if (graphId == null || graphId.isBlank() || runId == null || runId.isBlank()
                || contentHash == null || contentHash.isBlank()) {
            throw new GraphIngestRejected(400, "GRAPH_RUN_INVALID");
        }
        requireSafeIdentities(graphId, runId, incoming);
        if (coordinator != null) {
            coordinator.execute("run", systemKey, runId, () -> {
                submitLocked(systemKey, graphId, runId, contentHash, difyWorkflowVersion, finishedAt, totalSteps, incoming, sourceStatus, difySource);
                return null;
            });
        } else {
            submitLocked(systemKey, graphId, runId, contentHash, difyWorkflowVersion, finishedAt, totalSteps, incoming, sourceStatus, difySource);
        }
    }

    private void submitLocked(String systemKey, String graphId, String runId, String contentHash,
                              String difyWorkflowVersion, Instant finishedAt, Integer totalSteps,
                              List<ExecutionInput> incoming, String sourceStatus, DifySourceDomain difySource) {
        boolean requiresManifest = difyNativeAdmission != null && difyNativeAdmission.manifestManaged(systemKey);
        if (requiresManifest && !difyNativeAdmission.allowsGraphSource(
                systemKey, difySource, difyWorkflowVersion, graphId, true)) {
            throw new GraphIngestRejected(403, "DIFY_SOURCE_DOMAIN_DENIED");
        }
        List<GraphRunMerge.ExecutionRow> stored = new ArrayList<>();
        Map<String, GraphRunExecution> existingEntities = new LinkedHashMap<>();
        GraphRunBinding binding = bindings.findBySystemKeyAndRunId(systemKey, runId).orElse(null);
        if (binding != null && binding.sourceDomain() != null && difySource != null
                && !binding.sourceDomain().equals(difySource)) {
            throw new GraphIngestRejected(409, "DIFY_SOURCE_CONFLICT");
        }
        if (!requiresManifest && difySource != null && (difyNativeAdmission == null
                || !difyNativeAdmission.allowsGraphSource(systemKey, difySource))) {
            throw new GraphIngestRejected(403, "DIFY_SOURCE_DOMAIN_DENIED");
        }
        if (binding != null) {
            for (GraphRunExecution row : executions.findBySystemKeyAndRunIdOrderByStepIndexAsc(systemKey, runId)) {
                existingEntities.put(row.getExecutionId(), row);
                stored.add(new GraphRunMerge.ExecutionRow(
                        row.getExecutionId(), row.getNodeId(), row.getPredecessorNodeId(), row.getStepIndex()));
            }
        }
        List<GraphRunMerge.ExecutionRow> next;
        try {
            if (binding != null) {
                GraphRunMerge.requireCompatible(new GraphRunMerge.RunFields(binding.getGraphId(),
                        binding.getContentHash(), binding.getDifyWorkflowVersion(), binding.getFinishedAt(),
                        binding.getTotalSteps(), binding.getSourceStatus()),
                        new GraphRunMerge.RunFields(graphId, contentHash, difyWorkflowVersion,
                                finishedAt, totalSteps, sourceStatus));
            }
            next = GraphRunMerge.merge(
                    binding == null ? null : binding.getContentHash(),
                    stored,
                    contentHash,
                    toRows(incoming));
        } catch (GraphRunMerge.Conflict ex) {
            throw new GraphIngestRejected(409, "GRAPH_RUN_CONFLICT");
        }
        if (binding != null && binding.sourceDomain() != null && difySource == null && !next.equals(stored)) {
            throw new GraphIngestRejected(409, "DIFY_SOURCE_EXECUTION_SET_CONFLICT");
        }
        GraphTopology topology = topologies.findBySystemKeyAndGraphIdAndContentHash(systemKey, graphId, contentHash)
                .orElseThrow(() -> new GraphIngestRejected(400, "CONTENT_HASH_UNKNOWN"));
        if (difySource != null && (!"workflow_snapshot".equals(topology.getTopologySource())
                || !difyWorkflowVersion.equals(topology.getDifyWorkflowVersion()))) {
            throw new GraphIngestRejected(409, "DIFY_SOURCE_TOPOLOGY_CONFLICT");
        }
        if (difySource != null && !new java.util.HashSet<>(next).equals(new java.util.HashSet<>(toRows(incoming)))) {
            throw new GraphIngestRejected(409, "DIFY_SOURCE_EXECUTION_SET_CONFLICT");
        }
        if (binding == null) {
            binding = new GraphRunBinding();
            binding.setSystemKey(systemKey);
            binding.setGraphId(graphId);
            binding.setRunId(runId);
            binding.setContentHash(contentHash);
            binding.setRevision(topology.getRevision());
        }
        if (binding.getDifyWorkflowVersion() == null) {
            binding.setDifyWorkflowVersion(difyWorkflowVersion);
        }
        if (binding.getFinishedAt() == null) {
            binding.setFinishedAt(finishedAt == null ? null : finishedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        }
        if (binding.getTotalSteps() == null) {
            binding.setTotalSteps(totalSteps);
        }
        if (binding.getSourceStatus() == null) binding.setSourceStatus(sourceStatus);
        if (difySource != null) binding.bindSourceDomain(difySource);
        bindings.save(binding);
        List<GraphRunExecution> rows = new ArrayList<>();
        for (GraphRunMerge.ExecutionRow row : next) {
            GraphRunExecution entity = existingEntities.getOrDefault(row.executionId(), new GraphRunExecution());
            entity.setSystemKey(systemKey);
            entity.setRunId(runId);
            entity.setExecutionId(row.executionId());
            entity.setNodeId(row.nodeId());
            entity.setPredecessorNodeId(row.predecessorNodeId());
            entity.setStepIndex(row.index());
            rows.add(entity);
        }
        executions.saveAll(rows);
    }

    private static List<GraphRunMerge.ExecutionRow> toRows(List<ExecutionInput> incoming) {
        List<GraphRunMerge.ExecutionRow> rows = new ArrayList<>();
        if (incoming == null) {
            return rows;
        }
        for (ExecutionInput row : incoming) {
            if (row == null || row.executionId() == null || row.executionId().isBlank()
                    || row.nodeId() == null || row.nodeId().isBlank()) {
                throw new GraphIngestRejected(400, "GRAPH_RUN_INVALID");
            }
            if (GraphIdentitySafety.isUnsafeIdentifier(row.executionId())
                    || GraphIdentitySafety.isUnsafeIdentifier(row.nodeId())
                    || GraphIdentitySafety.isUnsafeIdentifier(row.predecessorNodeId())) {
                throw new GraphIngestRejected(422, "GRAPH_IDENTIFIER_SENSITIVE");
            }
            rows.add(new GraphRunMerge.ExecutionRow(
                    row.executionId(), row.nodeId(), row.predecessorNodeId(), row.index()));
        }
        return rows;
    }

    private static void requireSafeIdentities(String graphId, String runId, List<ExecutionInput> incoming) {
        if (GraphIdentitySafety.isUnsafeIdentifier(graphId) || GraphIdentitySafety.isUnsafeIdentifier(runId)) {
            throw new GraphIngestRejected(422, "GRAPH_IDENTIFIER_SENSITIVE");
        }
        if (incoming == null) return;
        for (ExecutionInput row : incoming) {
            if (row != null && (GraphIdentitySafety.isUnsafeIdentifier(row.executionId())
                    || GraphIdentitySafety.isUnsafeIdentifier(row.nodeId())
                    || GraphIdentitySafety.isUnsafeIdentifier(row.predecessorNodeId()))) {
                throw new GraphIngestRejected(422, "GRAPH_IDENTIFIER_SENSITIVE");
            }
        }
    }
}
