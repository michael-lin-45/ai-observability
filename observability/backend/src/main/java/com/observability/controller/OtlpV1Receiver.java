package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.observability.openjiuwen.NormalizedOtlpIngest;
import com.observability.openjiuwen.OtlpProtobufIngest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * OTLP 备用接收控制器 — 映射 /v1/* 路径（OTel Collector 标准路径，不含 /api 前缀）
 *
 * POST /v1/metrics — OTel Collector 上报 Metrics
 * POST /v1/traces  — OTel Collector 上报 Traces
 * POST /v1/logs    — OTel Collector 上报 Logs
 */
@Slf4j
@RestController
@RequestMapping("/v1")
public class OtlpV1Receiver {

    private final NormalizedOtlpIngest ingest;
    private final OtlpProtobufIngest protobuf;

    public OtlpV1Receiver(NormalizedOtlpIngest ingest, OtlpProtobufIngest protobuf) {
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
        log.debug("[OTLP/v1] Received metrics");
        return ApiResponse.ok(ingest.ingestMetricsJson(payload));
    }

    public ApiResponse<Map<String,Object>> receiveTraces(JsonNode payload)throws JsonProcessingException{return receiveTraces(payload,null);}
    @PostMapping(value = "/traces", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveTraces(@RequestBody JsonNode payload,jakarta.servlet.http.HttpServletRequest request) throws JsonProcessingException {
        log.debug("[OTLP/v1] Received traces");
        return ApiResponse.ok(ingest.ingest("traces", payload,com.observability.ingest.NativeDiagnosticIngress.requestContext(request)));
    }

    @PostMapping(value = "/logs", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveLogs(@RequestBody JsonNode payload) throws JsonProcessingException {
        log.debug("[OTLP/v1] Received logs");
        return ApiResponse.ok(ingest.ingest("logs", payload));
    }
}
