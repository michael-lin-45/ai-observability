package com.observability.controller;

import java.util.Map;

import com.observability.dto.ApiResponse;
import com.observability.security.AccessDelegationGuard;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SecurityAdminException;
import com.observability.security.SecurityAuditService;
import com.observability.security.SystemScopeAdminService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reads and edits which systems an account may see. Everything here is an admin write on purpose:
 * a query parameter must never be able to widen its own range (ruling R-41, invariant I-14).
 */
@RestController
@RequestMapping("/api/v1/admin/system-scope")
public class AdminSystemScopeController {

    private final SystemScopeAdminService scopeAdmin;
    private final SecurityAuditService auditService;
    private AccessDelegationGuard delegationGuard;
    private com.observability.security.SystemScopeService systemScopeService;

    @Autowired(required = false)
    void setDelegationGuard(AccessDelegationGuard delegationGuard) {
        this.delegationGuard = delegationGuard;
    }

    @Autowired(required = false)
    void setSystemScopeService(com.observability.security.SystemScopeService systemScopeService) {
        this.systemScopeService = systemScopeService;
    }

    public AdminSystemScopeController(SystemScopeAdminService scopeAdmin, SecurityAuditService auditService) {
        this.scopeAdmin = scopeAdmin;
        this.auditService = auditService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('OBS_ROLE_READ')")
    public ApiResponse<Map<String, Object>> list(
            @RequestParam long userId,
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        java.util.List<String> keys = scopeAdmin.grantedSystemKeys(userId);
        if (principal != null && delegationGuard != null && !delegationGuard.isSuperAdmin(principal)
                && systemScopeService != null) {
            java.util.Set<String> visible = systemScopeService.visibleSystemKeys(
                    principal, com.observability.security.PermissionCodes.OBS_ROLE_READ);
            keys = keys.stream().filter(visible::contains).toList();
        }
        return ApiResponse.ok(Map.of(
                "userId", userId,
                "systemKeys", keys,
                "seeded", scopeAdmin.hasBeenSeeded(userId)));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> grant(
            @RequestBody ScopeRequest body,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest request) {
        String key = body.systemKey() == null ? "" : body.systemKey().trim();
        if (delegationGuard != null && !key.isEmpty()) {
            try {
                delegationGuard.assertCanDelegateLegacySystemGrant(principal, body.userId(), key, request);
            } catch (SecurityAdminException forbidden) {
                return ResponseEntity.status(forbidden.getHttpStatus())
                        .body(ApiResponse.error(forbidden.getCode(), forbidden.getMessage()));
            }
        }
        try {
            scopeAdmin.grant(body.userId(), body.systemKey(), actor(principal));
        } catch (IllegalArgumentException invalid) {
            auditService.record(principal,"SYSTEM_SCOPE_GRANT","USER_SYSTEM_SCOPE",String.valueOf(body.userId()),
                    "DENIED",Map.of("systemKey",key),request);
            // 授予未登记系统是用法错误，冒成 500 会让人以为写路径坏了。
            return ResponseEntity.badRequest().body(ApiResponse.error(400, invalid.getMessage()));
        }
        audit(principal, request, "SYSTEM_SCOPE_GRANT", body);
        return ResponseEntity.ok(ApiResponse.ok(Map.of("userId", body.userId(),
                "systemKeys", scopeAdmin.grantedSystemKeys(body.userId()))));
    }

    @DeleteMapping
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> revoke(
            @RequestParam long userId,
            @RequestParam String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest request) {
        String key = systemKey == null ? "" : systemKey.trim();
        if (delegationGuard != null && !key.isEmpty()) {
            try {
                delegationGuard.assertCanDelegateLegacySystemGrant(principal, userId, key, request);
            } catch (SecurityAdminException forbidden) {
                return ResponseEntity.status(forbidden.getHttpStatus())
                        .body(ApiResponse.error(forbidden.getCode(), forbidden.getMessage()));
            }
        }
        scopeAdmin.revoke(userId, systemKey, actor(principal));
        audit(principal, request, "SYSTEM_SCOPE_REVOKE", new ScopeRequest(userId, systemKey));
        return ResponseEntity.ok(ApiResponse.ok(Map.of("userId", userId,
                "systemKeys", scopeAdmin.grantedSystemKeys(userId))));
    }

    private void audit(CurrentUserPrincipal principal, HttpServletRequest request,
                        String action, ScopeRequest body) {
        if (auditService == null) {
            return;
        }
        // 目标是别人的账号，授权写操作必须留痕；details 只用审计白名单允许的键。
        auditService.record(principal, action, "USER_SYSTEM_SCOPE", String.valueOf(body.userId()),
                "SUCCESS", Map.of("systemKey",body.systemKey().trim()), request);
    }

    private String actor(CurrentUserPrincipal principal) {
        return principal == null ? "unknown" : principal.getUsername();
    }

    /** Grant payload; there is deliberately no list field, so a request cannot self-expand a range. */
    public record ScopeRequest(long userId, String systemKey) {
    }
}
