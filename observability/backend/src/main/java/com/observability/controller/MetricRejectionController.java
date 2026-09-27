package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.ObsMetricRejection;
import com.observability.metrics.ObsMetricRejectionRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Rejection ledger read API. Authorized by the existing {@code /api/v1/admin/**}
 * matcher. No new permission code is introduced while RBAC is in flight.
 */
@RestController
@RequestMapping("/api/v1/admin/metric-rejections")
public class MetricRejectionController {

    private final ObsMetricRejectionRepository repository;
    private final MetricRejectionLedger ledger;

    public MetricRejectionController(ObsMetricRejectionRepository repository, MetricRejectionLedger ledger) {
        this.repository = repository;
        this.ledger = ledger;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> list(
            @RequestParam(required = false) String systemKey,
            @RequestParam(required = false) Instant since) {
        ledger.flush();
        Instant cutoff = since == null ? Instant.EPOCH : since;
        List<ObsMetricRejection> rows = systemKey == null || systemKey.isBlank()
                ? repository.findByLastSeenAtGreaterThanEqualOrderByCountValueDesc(cutoff)
                : repository.findBySystemKeyAndLastSeenAtGreaterThanEqualOrderByCountValueDesc(systemKey, cutoff);
        List<Map<String, Object>> body = rows.stream().map(row -> {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("system_key", row.getSystemKey());
            one.put("source_metric_name", row.getSourceMetricName());
            one.put("reason", row.getReason());
            one.put("detail", row.getDetail());
            one.put("count_value", row.getCountValue());
            one.put("sample_hash", row.getSampleHash());
            one.put("first_seen_at", row.getFirstSeenAt());
            one.put("last_seen_at", row.getLastSeenAt());
            return one;
        }).toList();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("rows", body);
        return ApiResponse.ok(payload);
    }
}
