package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.observability.openjiuwen.NormalizedOtlpIngest;
import com.observability.openjiuwen.OtlpProtobufIngest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.Map;

/**
 * Legacy OTLP ingest under {@code /api/v1}. Collector standard path is {@code /v1}.
 * Kept as an exact compatibility alias for exporters that still use the
 * historical /api/v1 prefix.  The FilterChain requires the independent
 * OBS_INGEST_TOKEN before any of these methods can execute.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1")
public class OTLPReceiverController {

    private final NormalizedOtlpIngest ingest;
    private final OtlpProtobufIngest protobuf;

    public OTLPReceiverController(NormalizedOtlpIngest ingest, OtlpProtobufIngest protobuf) {
        this.ingest = ingest;
        this.protobuf = protobuf;
    }

    public org.springframework.http.ResponseEntity<byte[]> receiveProtobuf(String signal,byte[] payload){return receiveProtobuf(signal,payload,null);}
    @PostMapping(value = "/{signal:traces|metrics|logs}", consumes = OtlpProtobufIngest.CONTENT_TYPE)
    public org.springframework.http.ResponseEntity<byte[]> receiveProtobuf(
            @PathVariable String signal, @RequestBody(required = false) byte[] payload,jakarta.servlet.http.HttpServletRequest request) {
        return protobuf.ingest(signal, payload,com.observability.ingest.NativeDiagnosticIngress.requestContext(request));
    }

    @PostMapping(value = "/metrics", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveMetrics(@RequestBody byte[] payload) throws JsonProcessingException {
        return ApiResponse.ok(ingest.ingestMetricsJson(payload));
    }

    public ApiResponse<Map<String,Object>> receiveTraces(JsonNode payload)throws JsonProcessingException{return receiveTraces(payload,null);}
    @PostMapping(value = "/traces", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveTraces(@RequestBody JsonNode payload,jakarta.servlet.http.HttpServletRequest request) throws JsonProcessingException {
        return ApiResponse.ok(ingest.ingest("traces", payload,com.observability.ingest.NativeDiagnosticIngress.requestContext(request)));
    }

    @PostMapping(value = "/logs", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveLogs(@RequestBody JsonNode payload) throws JsonProcessingException {
        return ApiResponse.ok(ingest.ingest("logs", payload));
    }
}
