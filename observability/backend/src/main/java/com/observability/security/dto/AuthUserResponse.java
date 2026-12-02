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
        String systemScopeRevision) {

    public AuthUserResponse(Long id,String username,String displayName,boolean mustChangePassword,
                            List<String> roles,List<String> permissions,Map<String,Boolean> featureFlags) {
        this(id,username,displayName,mustChangePassword,roles,permissions,featureFlags,List.of(),null);
    }

    /** Monitoring pages need display flags even for users without OBS_SETTINGS_READ. */
    public static AuthUserResponse from(CurrentUserPrincipal principal, Map<String, Boolean> featureFlags,
                                        SystemScopeView scope) {
        return new AuthUserResponse(
                principal.getUserId(),
                principal.getUsername(),
                principal.getDisplayName(),
                principal.isMustChangePassword(),
                principal.getRoleCodes().stream().sorted().toList(),
                principal.getPermissionCodes().stream().sorted().toList(),
                featureFlags,
                scope == null ? List.of() : scope.readableSystemKeys(),
                scope == null ? null : scope.systemScopeRevision());
    }
}
