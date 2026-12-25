package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.ingest.SourceCapabilityRegistry;
import com.observability.security.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import java.util.LinkedHashMap;

@RestController
@RequestMapping("/api/v1/source-capabilities")
public class SourceCapabilityController {
    private final SourceCapabilityRegistry registry;
    private final SystemScopeService scopes;
    private final com.observability.ingest.SystemDirectory directory;
    private final com.observability.ingest.ProfileMetricDispositionView dispositions;
    private final com.observability.metrics.NativeToolSourcePreview toolSource;
    public SourceCapabilityController(SourceCapabilityRegistry registry, SystemScopeService scopes,
            com.observability.ingest.SystemDirectory directory, com.observability.ingest.ProfileMetricDispositionView dispositions,
            com.observability.metrics.NativeToolSourcePreview toolSource) {
        this.registry = registry; this.scopes = scopes; this.directory = directory; this.dispositions = dispositions; this.toolSource = toolSource;
    }
    @GetMapping
    @PreAuthorize("hasAnyAuthority('OBS_DASHBOARD_READ','OBS_METRICS_READ','OBS_SESSION_READ','OBS_TRACE_READ','OBS_LOG_READ','OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> list(@RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        var readable = scopes.requireReadableSystemsForAnyPermission(
                systemKey,
                java.util.List.of(
                        PermissionCodes.OBS_DASHBOARD_READ,
                        PermissionCodes.OBS_METRICS_READ,
                        PermissionCodes.OBS_SESSION_READ,
                        PermissionCodes.OBS_TRACE_READ,
                        PermissionCodes.OBS_LOG_READ,
                        PermissionCodes.OBS_INSIGHT_READ),
                principal);
        if (readable.isEmpty()) throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        Map<String,Object> body = new LinkedHashMap<>(registry.snapshot(readable));
        java.util.Set<String> profiles = directory.systems().stream().filter(system -> readable.contains(system.systemKey()))
                .map(com.observability.ingest.RegisteredSystem::mappingProfile).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        body.put("metric_dispositions", dispositions.forProfiles(profiles));
        if (readable.contains(com.observability.metrics.NativeToolSourcePreview.SYSTEM)) {
            body.put("native_tool_source_preview", com.observability.metrics.NativeToolSourcePreview.VERSION);
        }
        return ApiResponse.ok(body);
    }

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<com.observability.metrics.NativeToolSourcePreview.Preview> toolCount(
            Map<String, String> params, CurrentUserPrincipal principal) {
        return toolCount(params, principal, null);
    }

    @GetMapping("/native-tool-count")
    @PreAuthorize("hasAuthority('OBS_METRICS_READ')")
    public ApiResponse<com.observability.metrics.NativeToolSourcePreview.Preview> toolCount(
            @RequestParam Map<String,String> params,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        String requestedKey = params.get("systemKey");
        var scope = ScopedReadResponse.scope(
                scopes,
                (requestedKey == null || requestedKey.isBlank())
                        ? SystemScopeRequestParser.ParsedScopeRequest.authorizedSet()
                        : SystemScopeRequestParser.ParsedScopeRequest.singleSystem(requestedKey.trim()),
                PermissionCodes.OBS_METRICS_READ,
                principal,
                httpRequest);
        if (!com.observability.metrics.NativeToolSourcePreview.SYSTEM.equals(params.get("systemKey"))) {
            throw new org.springframework.security.access.AccessDeniedException("Explicit bank system required");
        }
        if (!params.keySet().equals(java.util.Set.of("systemKey", "toolName", "from", "to"))) {
            throw new IllegalArgumentException("Only the fixed source filters are supported");
        }
        var query = com.observability.metrics.NativeToolSourcePreview.request(
                java.time.Instant.parse(params.get("from")), java.time.Instant.parse(params.get("to")),
                params.get("toolName"), scope.readableSystemKeys().stream().toList());
        return ScopedReadResponse.withScope(ApiResponse.ok(toolSource.preview(query)), scope);
    }

    @ExceptionHandler({IllegalArgumentException.class, java.time.format.DateTimeParseException.class})
    @ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
    public ApiResponse<Void> invalidToolSourceRequest() {
        return ApiResponse.error(400, "Invalid native tool source request");
    }
}
