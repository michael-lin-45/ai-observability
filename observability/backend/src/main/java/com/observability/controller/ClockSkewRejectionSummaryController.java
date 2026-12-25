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
    @org.springframework.beans.factory.annotation.Autowired private com.observability.security.SystemScopeService systemScopeService;

    public ClockSkewRejectionSummaryController(
            ObsMetricRejectionRepository repository,
            MetricRejectionLedger ledger) {
        this.repository = repository;
        this.ledger = ledger;
    }

    public ApiResponse<Map<String,Object>> getSummary() {
        throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
    }
    public ApiResponse<Map<String, Object>> getSummary(
            String systemKey,
            com.observability.security.CurrentUserPrincipal principal) {
        return getSummary(systemKey, principal, null);
    }

    @GetMapping("/clock-skew-rejections")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('OBS_METRICS_READ')")
    public ApiResponse<Map<String, Object>> getSummary(
            @org.springframework.web.bind.annotation.RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        var parsed = httpRequest != null
                ? com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest)
                : com.observability.security.SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        var scope = com.observability.security.ScopedReadResponse.scope(
                systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_METRICS_READ,
                principal, httpRequest);
        ledger.flush();
        long persisted = repository.sumClockSkewCountsScoped(scope.readableSystemKeys());
        long pending = ledger.pendingClockSkewCount(scope.readableSystemKeys());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", saturatedAdd(persisted, pending));
        result.put("sourceStatus", "FRESH");
        result.put("asOf", Instant.now());
        return com.observability.security.ScopedReadResponse.withScope(ApiResponse.ok(result),scope);
    }

    private static long saturatedAdd(long left, long right) {
        if (right > 0 && left > Long.MAX_VALUE - right) return Long.MAX_VALUE;
        return left + right;
    }
}
