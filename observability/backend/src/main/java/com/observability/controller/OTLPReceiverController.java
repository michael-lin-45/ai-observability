package com.observability.controller;

import com.observability.dto.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Legacy OTLP ingest under {@code /api/v1}. Collector standard path is {@code /v1}.
 * Kept as HTTP 410 so misconfigured exporters fail closed instead of silently dual-writing.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1")
public class OTLPReceiverController {

    @PostMapping(value = {"/metrics", "/traces", "/logs"}, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> gone() {
        log.warn("[OTLP] /api/v1 ingest is retired; use POST /v1/{{metrics|traces|logs}}");
        return ResponseEntity.status(HttpStatus.GONE)
                .body(ApiResponse.error(410, "Deprecated. Use POST /v1/metrics|/v1/traces|/v1/logs"));
    }
}
