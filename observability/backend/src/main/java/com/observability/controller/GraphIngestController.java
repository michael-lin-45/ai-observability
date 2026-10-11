package com.observability.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.observability.ingest.GraphIngestRejected;
import com.observability.ingest.GraphRunIngestService;
import com.observability.ingest.GraphTopologyIngestService;
import com.observability.security.IngestServicePrincipal;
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

    public GraphIngestController(GraphTopologyIngestService topologies, GraphRunIngestService runs) {
        this.topologies = topologies;
        this.runs = runs;
    }

    public record TopologyRequest(String systemKey, String graphId, String source,
                                  String difyWorkflowVersion, JsonNode definition) {
    }

    public record RunRequest(String systemKey, String graphId, String runId, String contentHash,
                             String difyWorkflowVersion, Instant finishedAt, Integer totalSteps,
                             List<GraphRunIngestService.ExecutionInput> executions) {
    }

    @PostMapping("/api/v1/graph-topologies")
    public ResponseEntity<?> topologies(@RequestBody TopologyRequest request) {
        try {
            TopologyRequest body = request == null
                    ? new TopologyRequest(null, null, null, null, null)
                    : request;
            return ResponseEntity.ok(topologies.publish(
                    principal(), body.systemKey(), body.graphId(), body.source(),
                    body.difyWorkflowVersion(), body.definition()));
        } catch (GraphIngestRejected ex) {
            return ResponseEntity.status(ex.status()).body(Map.of("code", ex.code()));
        }
    }

    @PostMapping("/api/v1/graph-runs")
    public ResponseEntity<?> runs(@RequestBody RunRequest request) {
        try {
            RunRequest body = request == null
                    ? new RunRequest(null, null, null, null, null, null, null, List.of())
                    : request;
            runs.submit(principal(), body.systemKey(), body.graphId(), body.runId(), body.contentHash(),
                    body.difyWorkflowVersion(), body.finishedAt(), body.totalSteps(), body.executions());
            return ResponseEntity.ok(Map.of("accepted", true));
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
