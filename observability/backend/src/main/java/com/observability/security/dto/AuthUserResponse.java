package com.observability.security.dto;

import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeView;

import java.util.List;
import java.util.Map;

/** Public authentication projection; never add password/session/token fields here. */
public record AuthUserResponse(
        Long id,
        String username,
        String displayName,
        boolean mustChangePassword,
        List<String> roles,
        List<String> permissions,
        Map<String, Boolean> featureFlags,
        List<String> readableSystemKeys,
        String systemScopeRevision,
        Map<String, String> systemDisplays,
        List<String> rollupSystemKeys,
        Map<String, List<String>> effectiveSystemsByPermission,
        Map<String, List<String>> rollupSystemsByPermission,
        Long accessRevision,
        Long rollupRevision) {

    public AuthUserResponse(Long id, String username, String displayName, boolean mustChangePassword,
                            List<String> roles, List<String> permissions, Map<String, Boolean> featureFlags) {
        this(id, username, displayName, mustChangePassword, roles, permissions, featureFlags,
                List.of(), null, Map.of(), List.of(), Map.of(), Map.of(), null, null);
    }

    public AuthUserResponse(Long id, String username, String displayName, boolean mustChangePassword,
                            List<String> roles, List<String> permissions, Map<String, Boolean> featureFlags,
                            List<String> readableSystemKeys, String systemScopeRevision,
                            Map<String, String> systemDisplays, List<String> rollupSystemKeys) {
        this(id, username, displayName, mustChangePassword, roles, permissions, featureFlags,
                readableSystemKeys, systemScopeRevision, systemDisplays, rollupSystemKeys,
                Map.of(), Map.of(), null, null);
    }

    /** Monitoring pages need display flags even for users without OBS_SETTINGS_READ. */
    public static AuthUserResponse from(CurrentUserPrincipal principal, Map<String, Boolean> featureFlags,
                                        SystemScopeView scope) {
        return from(principal, featureFlags, scope, Map.of(), null, Map.of(), Map.of(), null, null);
    }

    public static AuthUserResponse from(CurrentUserPrincipal principal, Map<String, Boolean> featureFlags,
                                        SystemScopeView scope, Map<String, String> systemDisplays) {
        return from(principal, featureFlags, scope, systemDisplays, null, Map.of(), Map.of(), null, null);
    }

    public static AuthUserResponse from(CurrentUserPrincipal principal, Map<String, Boolean> featureFlags,
                                        SystemScopeView scope, Map<String, String> systemDisplays,
                                        List<String> rollupSystemKeys) {
        return from(principal, featureFlags, scope, systemDisplays, rollupSystemKeys,
                Map.of(), Map.of(), null, null);
    }

    public static AuthUserResponse from(CurrentUserPrincipal principal, Map<String, Boolean> featureFlags,
                                        SystemScopeView scope, Map<String, String> systemDisplays,
                                        List<String> rollupSystemKeys,
                                        Map<String, List<String>> effectiveSystemsByPermission,
                                        Map<String, List<String>> rollupSystemsByPermission,
                                        Long accessRevision,
                                        Long rollupRevision) {
        List<String> readable = scope == null ? List.of() : scope.readableSystemKeys();
        return new AuthUserResponse(
                principal.getUserId(),
                principal.getUsername(),
                principal.getDisplayName(),
                principal.isMustChangePassword(),
                principal.getRoleCodes().stream().sorted().toList(),
                principal.getPermissionCodes().stream().sorted().toList(),
                featureFlags,
                readable,
                scope == null ? null : scope.systemScopeRevision(),
                systemDisplays == null ? Map.of() : Map.copyOf(systemDisplays),
                rollupSystemKeys == null ? readable : List.copyOf(rollupSystemKeys),
                effectiveSystemsByPermission == null ? Map.of() : Map.copyOf(effectiveSystemsByPermission),
                rollupSystemsByPermission == null ? Map.of() : Map.copyOf(rollupSystemsByPermission),
                accessRevision,
                rollupRevision);
    }
}
