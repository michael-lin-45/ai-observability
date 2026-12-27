package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.ObsMetricRejection;
import com.observability.metrics.ObsMetricRejectionRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Rejection ledger read API. The chain matcher on {@code /api/v1/admin/**} is only the first layer:
 * invariant I-10 requires a method-level {@link PreAuthorize} on every authorized read as well, so a
 * neighbour-rule change in the chain cannot silently expose this ledger. The authority is the one the
 * chain already demands ({@code OBS_ADMIN_DIAGNOSTICS}); no new permission code is introduced.
 *
 * <p>The readable range is resolved server-side. An omitted {@code systemKey} means "everything this
 * account is granted", never "every system in the estate", and the applied range is echoed as
 * {@code applied_systems} (ruling R-41, invariant I-14).</p>
 */
@RestController
@RequestMapping("/api/v1/admin/metric-rejections")
public class MetricRejectionController {

    private static final IngestMaskingPolicy MASKING = new IngestMaskingPolicy();
    private final ObsMetricRejectionRepository repository;
    private final MetricRejectionLedger ledger;
    private final SystemScopeService systemScopeService;

    public MetricRejectionController(
            ObsMetricRejectionRepository repository,
            MetricRejectionLedger ledger,
            SystemScopeService systemScopeService) {
        this.repository = repository;
        this.ledger = ledger;
        this.systemScopeService = systemScopeService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + PermissionCodes.OBS_ADMIN_DIAGNOSTICS + "')")
    public ApiResponse<Map<String, Object>> list(
            @RequestParam(required = false) String systemKey,
            @RequestParam(required = false) Instant since,
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        List<String> readable = systemScopeService.requireReadableSystems(
                systemKey, PermissionCodes.OBS_ADMIN_DIAGNOSTICS, principal);
        Instant cutoff = since == null ? Instant.EPOCH : since;
        Map<String, Object> payload = new LinkedHashMap<>();
        if (readable.isEmpty()) {
            throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        ledger.flush();
        List<ObsMetricRejection> rows = repository
                .findBySystemKeyInAndLastSeenAtGreaterThanEqualOrderByCountValueDesc(readable, cutoff);
        List<Map<String, Object>> body = rows.stream().map(row -> {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("system_key", row.getSystemKey());
            // Historical rows may predate write-side masking. Never mutate the managed entity.
            one.put("source_metric_name", MASKING.maskText(row.getSourceMetricName()));
            one.put("reason", row.getReason());
            one.put("detail", row.getDetail());
            one.put("count_value", row.getCountValue());
            one.put("sample_hash", row.getSampleHash());
            one.put("first_seen_at", row.getFirstSeenAt());
            one.put("last_seen_at", row.getLastSeenAt());
            return one;
        }).toList();
        payload.put("rows", body);
        payload.put("applied_systems", readable);
        return ApiResponse.ok(payload);
    }
}
