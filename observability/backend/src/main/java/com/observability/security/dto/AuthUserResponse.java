package com.observability.security.dto;

import com.observability.security.CurrentUserPrincipal;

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

    public static AuthUserResponse from(CurrentUserPrincipal principal, boolean aiInsightsEnabled,
            boolean redactUserDataEnabled, com.observability.security.SystemScopeView scope) {
        AuthUserResponse base=from(principal,aiInsightsEnabled,redactUserDataEnabled);
        return new AuthUserResponse(base.id(),base.username(),base.displayName(),base.mustChangePassword(),
                base.roles(),base.permissions(),base.featureFlags(),scope.readableSystemKeys(),scope.systemScopeRevision());
    }

    /**
     * {@code redactUserData} is projected here for the same reason as {@code aiInsights}: the
     * masking mode is a render input for monitoring pages, while {@code GET /settings} needs
     * OBS_SETTINGS_READ, which VIEWER does not have. Without this projection a VIEWER silently
     * renders unmasked user data even when the operator turned masking on.
     */
    public static AuthUserResponse from(CurrentUserPrincipal principal, boolean aiInsightsEnabled,
                                        boolean redactUserDataEnabled) {
        return new AuthUserResponse(
                principal.getUserId(),
                principal.getUsername(),
                principal.getDisplayName(),
                principal.isMustChangePassword(),
                principal.getRoleCodes().stream().sorted().toList(),
                principal.getPermissionCodes().stream().sorted().toList(),
                Map.of("aiInsights", aiInsightsEnabled, "redactUserData", redactUserDataEnabled));
    }
}
