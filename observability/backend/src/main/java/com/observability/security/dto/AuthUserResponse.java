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
        Map<String, Boolean> featureFlags) {

    public static AuthUserResponse from(CurrentUserPrincipal principal) {
        return from(principal, false);
    }

    public static AuthUserResponse from(CurrentUserPrincipal principal, boolean aiInsightsEnabled) {
        return new AuthUserResponse(
                principal.getUserId(),
                principal.getUsername(),
                principal.getDisplayName(),
                principal.isMustChangePassword(),
                principal.getRoleCodes().stream().sorted().toList(),
                principal.getPermissionCodes().stream().sorted().toList(),
                Map.of("aiInsights", aiInsightsEnabled));
    }
}
