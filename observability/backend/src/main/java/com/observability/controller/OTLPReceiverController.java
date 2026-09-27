package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.service.OtlpParserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    private final OtlpParserService parserService;

    public OTLPReceiverController(OtlpParserService parserService) {
        this.parserService = parserService;
    }

    @PostMapping(value = "/metrics", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveMetrics(@RequestBody OtlpMetricPayload payload) {
        return ApiResponse.ok(Map.of("parsed", parserService.parseMetrics(payload)));
    }

    @PostMapping(value = "/traces", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveTraces(@RequestBody OtlpTracePayload payload) {
        OtlpParserService.ParseOutcome outcome = parserService.parseTracesOutcome(payload);
        return ApiResponse.ok(Map.of(
                "parsed", outcome.parsed(),
                "failed", outcome.failed(),
                "partial", outcome.partial()));
    }

    @PostMapping(value = "/logs", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> receiveLogs(@RequestBody OtlpLogPayload payload) {
        return ApiResponse.ok(Map.of("parsed", parserService.parseLogs(payload)));
    }
}
