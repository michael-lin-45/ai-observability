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
        List<String> rollupSystemKeys) {

    public AuthUserResponse(Long id,String username,String displayName,boolean mustChangePassword,
                            List<String> roles,List<String> permissions,Map<String,Boolean> featureFlags) {
        this(id,username,displayName,mustChangePassword,roles,permissions,featureFlags,List.of(),null,Map.of(),List.of());
    }

    /** Monitoring pages need display flags even for users without OBS_SETTINGS_READ. */
    public static AuthUserResponse from(CurrentUserPrincipal principal, Map<String, Boolean> featureFlags,
                                        SystemScopeView scope) {
        return from(principal, featureFlags, scope, Map.of(), null);
    }

    public static AuthUserResponse from(CurrentUserPrincipal principal, Map<String, Boolean> featureFlags,
                                        SystemScopeView scope, Map<String, String> systemDisplays) {
        return from(principal, featureFlags, scope, systemDisplays, null);
    }

    public static AuthUserResponse from(CurrentUserPrincipal principal, Map<String, Boolean> featureFlags,
                                        SystemScopeView scope, Map<String, String> systemDisplays,
                                        List<String> rollupSystemKeys) {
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
                rollupSystemKeys == null ? readable : List.copyOf(rollupSystemKeys));
    }
}
