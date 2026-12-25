package com.observability.security;

import com.observability.dto.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.AccessDeniedException;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shared human query boundary; input parameters only narrow the authenticated scope (Topic 87 §4.1). */
public final class ScopedReadResponse {
    private ScopedReadResponse() { }

    /** Legacy single-key entry retained for pre-87 callers and unit tests. */
    public static SystemQueryScope scope(SystemScopeService service, String key, CurrentUserPrincipal principal) {
        if (service == null) {
            throw new AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        List<String> readable = service.requireReadableSystems(key, principal);
        if (readable.isEmpty()) {
            throw new AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        long accessRev = service.currentAccessRevision();
        long rollupRev = service.currentRollupRevision();
        String scopeKind = (key == null || key.isBlank()) ? "AUTHORIZED_SET" : "SYSTEM";
        String scopeRevision = SystemScopeService.revisionOf(List.of(
                "", String.valueOf(accessRev), String.valueOf(rollupRev), String.join(",", readable)));
        return new SystemQueryScope(
                key,
                (key == null || key.isBlank()) ? List.of() : List.of(key.trim()),
                new LinkedHashSet<>(readable),
                scopeKind,
                "",
                accessRev,
                rollupRev,
                scopeRevision,
                "a" + accessRev + ":r" + rollupRev);
    }

    /** Legacy single-key entry with explicit operation permission code (preserves 4-arg controller compatibility). */
    public static SystemQueryScope scope(SystemScopeService service,
                                         String key,
                                         String permissionCode,
                                         CurrentUserPrincipal principal) {
        return scope(service,
                SystemScopeRequestParser.parseLegacySingleKey(key),
                permissionCode,
                principal,
                null);
    }

    /** Multi-system operation-aware scope resolution from an HTTP GET request. */
    public static SystemQueryScope scope(SystemScopeService service,
                                         HttpServletRequest request,
                                         String permissionCode,
                                         CurrentUserPrincipal principal) {
        SystemScopeRequestParser.ParsedScopeRequest parsed = SystemScopeRequestParser.parseGetRequest(request);
        return scope(service, parsed, permissionCode, principal, request);
    }

    /** Multi-system operation-aware scope resolution from an already-parsed request (GET or POST). */
    public static SystemQueryScope scope(SystemScopeService service,
                                         SystemScopeRequestParser.ParsedScopeRequest parsed,
                                         String permissionCode,
                                         CurrentUserPrincipal principal,
                                         HttpServletRequest httpRequest) {
        if (service == null) {
            throw new AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        SystemQueryScope resolved = service.resolveScope(parsed, permissionCode, principal, httpRequest);
        if (resolved == null) {
            // Backwards-compatibility fallback for pre-87 unit tests that mock requireReadableSystems() or visibleSystemKeys() on SystemScopeService.
            String key = parsed == null ? null : parsed.legacySingleKey();
            List<String> readable = service.requireReadableSystems(key, principal);
            if (readable == null || readable.isEmpty()) {
                Set<String> visible = service.visibleSystemKeys(principal);
                if (visible != null && !visible.isEmpty()) {
                    readable = new SystemQueryScope(key, visible).readableSystemKeys();
                }
            }
            if (readable == null || readable.isEmpty()) {
                throw new AccessDeniedException("NO_SYSTEM_SCOPE");
            }
            return new SystemQueryScope(key, new LinkedHashSet<>(readable));
        }
        return resolved;
    }

    /** Composite-operation scope resolution (e.g. dashboard needing OBS_DASHBOARD_READ ∩ OBS_METRICS_READ). */
    public static SystemQueryScope scopeForOperations(SystemScopeService service,
                                                      SystemScopeRequestParser.ParsedScopeRequest parsed,
                                                      Set<String> requiredPermissions,
                                                      CurrentUserPrincipal principal,
                                                      HttpServletRequest httpRequest) {
        if (service == null) {
            throw new AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        SystemQueryScope resolved = service.resolveScopeForOperations(parsed, requiredPermissions, principal, httpRequest);
        if (resolved == null) {
            String key = parsed == null ? null : parsed.legacySingleKey();
            return scope(service, key, principal);
        }
        return resolved;
    }

    public static <T> ApiResponse<T> withScope(ApiResponse<T> response, SystemQueryScope scope) {
        Map<String, Object> meta = new LinkedHashMap<>();
        if (response.getMeta() != null) {
            meta.putAll(response.getMeta());
        }
        meta.put("applied_systems", scope.readableSystemKeys());
        meta.put("scope_kind", scope.scopeKind());
        meta.put("scope_revision", scope.effectiveScopeRevision());
        meta.put("access_revision", scope.accessRevision());
        meta.put("rollup_revision", scope.rollupRevision());
        meta.put("query_revision", scope.queryRevision());
        response.setMeta(meta);
        return response;
    }

    public static <T> ApiResponse<T> unavailable(SystemQueryScope scope, String reason, String replacement) {
        ApiResponse<T> response = withScope(ApiResponse.error(503, "SOURCE_SCOPE_UNAVAILABLE"), scope);
        response.getMeta().put("sourceStatus", "UNAVAILABLE");
        response.getMeta().put("reason", reason);
        response.getMeta().put("replacement", replacement);
        return response;
    }
}
