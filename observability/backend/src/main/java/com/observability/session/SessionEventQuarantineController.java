package com.observability.session;

import com.observability.dto.ApiResponse;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Bounded metadata-only quarantine read; no raw payload, even for an administrator. */
@RestController
@RequestMapping("/api/v1/admin/session-event-quarantine")
public class SessionEventQuarantineController {
    private final SessionEventQuarantineRepository repository;
    private final SystemScopeService scopes;
    private final com.observability.ingest.IngestMaskingPolicy masking;
    public SessionEventQuarantineController(SessionEventQuarantineRepository repository, SystemScopeService scopes,
            com.observability.ingest.IngestMaskingPolicy masking) {
        this.repository = repository; this.scopes = scopes; this.masking = masking;
    }
    @GetMapping
    @PreAuthorize("hasAuthority('" + PermissionCodes.OBS_ADMIN_DIAGNOSTICS + "')")
    public ApiResponse<Map<String, Object>> list(@RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        var systems = scopes.requireReadableSystems(
                systemKey, PermissionCodes.OBS_ADMIN_DIAGNOSTICS, principal);
        if (systems.isEmpty()) throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        List<Map<String, Object>> rows = repository.findBySystemKeyInOrderByReceivedAtDesc(systems,
                org.springframework.data.domain.PageRequest.of(0, 100)).stream().map(row -> {
            Map<String, Object> one = new LinkedHashMap<>();
            // Historical unsupported envelopes predate safe metadata validation. A metadata-only
            // response still needs value governance; never rewrite stored audit identities here.
            one.put("system_key", row.getSystemKey()); one.put("producer", masking.maskText(row.getProducer()));
            one.put("event_id", masking.maskText(row.getEventId())); one.put("session_id", masking.maskText(row.getSessionId()));
            one.put("payload_digest", row.getPayloadDigest()); one.put("reason_code", row.getReasonCode());
            one.put("received_at", row.getReceivedAt()); return one;
        }).toList();
        return ApiResponse.ok(Map.of("rows", rows, "applied_systems", systems, "limit", 100));
    }
}
