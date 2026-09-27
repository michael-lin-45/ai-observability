package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.service.OtlpParserService;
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

    private final OtlpParserService parserService;

    public OtlpV1Receiver(OtlpParserService parserService) {
        this.parserService = parserService;
    }

    @PostMapping(value = "/metrics", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveMetrics(@RequestBody OtlpMetricPayload payload) {
        log.debug("[OTLP/v1] Received metrics");
        int parsed = parserService.parseMetrics(payload);
        return ApiResponse.ok(Map.of("parsed", parsed));
    }

    @PostMapping(value = "/traces", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveTraces(@RequestBody OtlpTracePayload payload) {
        log.debug("[OTLP/v1] Received traces");
        OtlpParserService.ParseOutcome outcome = parserService.parseTracesOutcome(payload);
        return ApiResponse.ok(Map.of(
                "parsed", outcome.parsed(),
                "failed", outcome.failed(),
                "partial", outcome.partial()));
    }

    @PostMapping(value = "/logs", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveLogs(@RequestBody OtlpLogPayload payload) {
        log.debug("[OTLP/v1] Received logs");
        int parsed = parserService.parseLogs(payload);
        return ApiResponse.ok(Map.of("parsed", parsed));
    }
}
