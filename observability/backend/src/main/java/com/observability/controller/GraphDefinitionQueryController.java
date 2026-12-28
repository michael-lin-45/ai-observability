package com.observability.controller;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.ApiResponse;
import com.observability.ingest.CanonicalJson;
import com.observability.ingest.DifyGraphNodeLabels;
import com.observability.ingest.DifyNativeAdmission;
import com.observability.ingest.GraphIdentitySafety;
import com.observability.ingest.GraphTopologyRepository;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.HashSet;
import java.util.Map;

/** Exact, authorized archive lookup; no global hash fallback or cache repair. */
@RestController
@RequestMapping("/api/v1/graph-definitions")
public class GraphDefinitionQueryController {
    private final GraphTopologyRepository repository;
    private final SystemScopeService scopes;
    private final ObjectMapper mapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DifyNativeAdmission difyNativeAdmission;
    public GraphDefinitionQueryController(GraphTopologyRepository repository, SystemScopeService scopes, ObjectMapper mapper) {
        this.repository=repository;this.scopes=scopes;this.mapper=mapper;
    }
    public record Definition(String systemKey,String graphId,String contentHash,long revision,String source,String definitionJson,
                             @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                             Map<String,String> nodeLabels) {}

    @GetMapping
    @PreAuthorize("hasAuthority('OBS_TRACE_READ')")
    @Transactional(readOnly=true)
    public ResponseEntity<ApiResponse<Definition>> get(@RequestParam String systemKey,@RequestParam String graphId,
            @RequestParam String contentHash,@AuthenticationPrincipal CurrentUserPrincipal principal) {
        if(systemKey.isBlank()||systemKey.length()>64||graphId.isBlank()||graphId.length()>128
                ||!contentHash.matches("[a-f0-9]{64}"))
            return ResponseEntity.badRequest().body(ApiResponse.error(400,"INVALID_GRAPH_DEFINITION_QUERY"));
        if(!scopes.visibleSystemKeys(principal, com.observability.security.PermissionCodes.OBS_TRACE_READ).contains(systemKey)
                || GraphIdentitySafety.isUnsafeIdentifier(graphId))return missing();
        var row=repository.findBySystemKeyAndGraphIdAndContentHash(systemKey,graphId,contentHash).orElse(null);
        if(row==null)return missing();
        var manifest = difyNativeAdmission == null ? null : difyNativeAdmission.manifestAccess(systemKey);
        if (manifest != null && (!"workflow_snapshot".equals(row.getTopologySource())
                || !manifest.allowsGraph(row.getDifyWorkflowVersion(), graphId, false))) return missing();
        try {
            String raw=row.getDefinitionJson();
            if(raw==null||IngestMaskingPolicy.wouldMaskText(raw))return missing();
            JsonNode json=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(raw);
            if(!json.isObject()||GraphIdentitySafety.hasUnsafeDefinition(json)||!json.path("nodes").isArray()
                    ||json.path("nodes").isEmpty()||!json.path("edges").isArray())return missing();
            var ids=new HashSet<String>();
            for(var node:json.path("nodes"))if(node.path("id").asText("").isBlank()||!ids.add(node.path("id").asText()))return missing();
            String declared=json.path("graphId").asText(json.path("graph_id").asText(""));
            if(!declared.isBlank()&&!declared.equals(graphId))return missing();
            String system=json.path("system").asText("");
            if(!system.isBlank()&&!system.equals(systemKey))return missing();
            String canonical=CanonicalJson.canonicalize(json);
            // JSON escapes can conceal sensitive non-identity text from the raw
            // check. Never return decoded text that would require masking: doing
            // so would either leak it or falsify the content-hash contract.
            if(IngestMaskingPolicy.wouldMaskText(canonical))return missing();
            // OTLP archives hash the exact producer bytes (including Unicode
            // escape spelling); published topologies may instead use the shared
            // canonical hash. Only return a representation matching the stored
            // identity. Never rewrite/re-hash an archived definition on read.
            String matched=CanonicalJson.sha256Hex(raw).equals(contentHash)?raw:canonical;
            if(!CanonicalJson.sha256Hex(matched).equals(contentHash))return missing();
            mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(matched);
            Map<String,String> nodeLabels = Map.of();
            if ("workflow_snapshot".equals(row.getTopologySource()) && row.getDifyNodeTypesJson() != null) {
                try {
                    nodeLabels = DifyGraphNodeLabels.project(json.path("nodes"), mapper.reader()
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(row.getDifyNodeTypesJson()));
                } catch (Exception invalidDisplayMetadata) {
                    // The independently verified definition remains readable.
                }
            }
            return ResponseEntity.ok(ApiResponse.ok(new Definition(systemKey,graphId,contentHash,row.getRevision(),row.getTopologySource(),matched,nodeLabels)));
        }catch(Exception invalidDefinition){return missing();}
    }
    private static ResponseEntity<ApiResponse<Definition>> missing(){
        return ResponseEntity.status(404).body(ApiResponse.error(404,"GRAPH_DEFINITION_NOT_FOUND"));
    }
}
