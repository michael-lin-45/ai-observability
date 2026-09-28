package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.ObsMetricRejectionRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Read-only, low-sensitivity count for latency-card quality annotations. */
@RestController
@RequestMapping("/api/v1/metrics")
public class ClockSkewRejectionSummaryController {

    private final ObsMetricRejectionRepository repository;
    private final MetricRejectionLedger ledger;

    public ClockSkewRejectionSummaryController(
            ObsMetricRejectionRepository repository,
            MetricRejectionLedger ledger) {
        this.repository = repository;
        this.ledger = ledger;
    }

    @GetMapping("/clock-skew-rejections")
    public ApiResponse<Map<String, Object>> getSummary() {
        ledger.flush();
        long persisted = repository.sumClockSkewCounts();
        long pending = ledger.pendingClockSkewCount();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", saturatedAdd(persisted, pending));
        result.put("sourceStatus", "FRESH");
        result.put("asOf", Instant.now());
        return ApiResponse.ok(result);
    }

    private static long saturatedAdd(long left, long right) {
        if (right > 0 && left > Long.MAX_VALUE - right) return Long.MAX_VALUE;
        return left + right;
    }
}
