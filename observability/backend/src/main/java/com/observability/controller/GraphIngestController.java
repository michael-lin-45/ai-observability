package com.observability.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.observability.ingest.DifySourceDomain;
import com.observability.ingest.GraphIngestRejected;
import com.observability.ingest.GraphRunIngestService;
import com.observability.ingest.GraphTopologyIngestService;
import com.observability.security.IngestServicePrincipal;
import com.observability.security.GraphWriterBindings;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
public class GraphIngestController {

    private final GraphTopologyIngestService topologies;
    private final GraphRunIngestService runs;

    private final GraphWriterBindings writers;

    public GraphIngestController(GraphTopologyIngestService topologies, GraphRunIngestService runs,
                                 GraphWriterBindings writers) {
        this.writers = writers;
        this.topologies = topologies;
        this.runs = runs;
    }

    public record TopologyRequest(String systemKey, String graphId, String source,
                                  String difyWorkflowVersion, JsonNode definition, JsonNode difyNodeTypes) {
    }

    public record RunRequest(String systemKey, String graphId, String runId, String contentHash,
                             String difyWorkflowVersion, Instant finishedAt, Integer totalSteps,
                             List<GraphRunIngestService.ExecutionInput> executions, String sourceStatus, DifySourceDomain difySource) {
    }

    @PostMapping("/api/v1/graph-topologies")
    public ResponseEntity<?> topologies(@RequestBody TopologyRequest request) {
        try {
            TopologyRequest body = request == null
                    ? new TopologyRequest(null, null, null, null, null, null)
                    : request;
            var actor = principal();
            writers.require(actor, body.systemKey(), body.difyNodeTypes() != null);
            return ResponseEntity.ok(topologies.publish(
                    actor, body.systemKey(), body.graphId(), body.source(),
                    body.difyWorkflowVersion(), body.definition(), body.difyNodeTypes()));
        } catch (GraphIngestRejected ex) {
            return ResponseEntity.status(ex.status()).body(Map.of("code", ex.code()));
        }
    }

    @PostMapping("/api/v1/graph-runs")
    public ResponseEntity<?> runs(@RequestBody RunRequest request) {
        try {
            RunRequest body = request == null
                    ? new RunRequest(null, null, null, null, null, null, null, List.of(), null, null)
                    : request;
            var actor = principal();
            writers.require(actor, body.systemKey(), body.sourceStatus() != null || body.difySource() != null);
            runs.submit(actor, body.systemKey(), body.graphId(), body.runId(), body.contentHash(),
                    body.difyWorkflowVersion(), body.finishedAt(), body.totalSteps(), body.executions(), body.sourceStatus(), body.difySource());
            return ResponseEntity.ok(Map.of("accepted", true));
        } catch (GraphIngestRejected ex) {
            return ResponseEntity.status(ex.status()).body(Map.of("code", ex.code()));
        }
    }

    public record LookupRequest(String systemKey, String runId) {}

    @PostMapping("/api/v1/graph-runs/lookup")
    public ResponseEntity<?> lookup(@RequestBody LookupRequest request) {
        try {
            var actor = principal();
            writers.require(actor, request.systemKey(), true);
            var result = runs.lookup(actor, request.systemKey(), request.runId());
            if (result.isEmpty()) return ResponseEntity.ok(Map.of("found", false));
            return ResponseEntity.ok(Map.of("found", true, "run", result.get()));
        } catch (GraphIngestRejected ex) {
            return ResponseEntity.status(ex.status()).body(Map.of("code", ex.code()));
        }
    }

    private static IngestServicePrincipal principal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof IngestServicePrincipal principal) {
            return principal;
        }
        throw new GraphIngestRejected(401, "AUTH_REQUIRED");
    }
}
