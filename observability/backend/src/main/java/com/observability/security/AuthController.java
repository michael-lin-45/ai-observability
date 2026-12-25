package com.observability.security;

import com.observability.dto.ApiResponse;
import com.observability.security.dto.AuthUserResponse;
import com.observability.security.dto.ChangePasswordRequest;
import com.observability.security.dto.CsrfResponse;
import com.observability.service.AuthorizedSystemSettings;
import com.observability.service.SettingsService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Authentication/session API; business/user administration APIs belong to later tasks. */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final SecuritySessionService sessionService;
    private final SettingsService settingsService;
    private final SystemScopeService systemScopeService;
    private AuthorizedSystemSettings authorizedSystemSettings;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAuthorizedSystemSettings(AuthorizedSystemSettings authorizedSystemSettings) {
        this.authorizedSystemSettings = authorizedSystemSettings;
    }

    public AuthController(SecuritySessionService sessionService, SettingsService settingsService) {
        this(sessionService,settingsService,null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AuthController(SecuritySessionService sessionService, SettingsService settingsService,
                          SystemScopeService systemScopeService) {
        this.sessionService = sessionService;
        this.settingsService = settingsService;
        this.systemScopeService = systemScopeService;
    }

    @GetMapping("/csrf")
    public ApiResponse<CsrfResponse> csrf(CsrfToken csrfToken, HttpServletRequest request) {
        Object rawToken = request.getAttribute(SpaCsrfTokenRequestHandler.RAW_TOKEN_ATTRIBUTE);
        String token = rawToken instanceof String raw ? raw : csrfToken.getToken();
        return ApiResponse.ok(new CsrfResponse(token, csrfToken.getHeaderName(),
                csrfToken.getParameterName()));
    }

    @GetMapping("/me")
    public ApiResponse<AuthUserResponse> me(@AuthenticationPrincipal CurrentUserPrincipal principal) {
        java.util.Map<String, String> names = authorizedSystemSettings == null || principal == null
                ? java.util.Map.of()
                : authorizedSystemSettings.displayNames(principal);
        java.util.List<String> rollup = systemScopeService == null || principal == null
                ? java.util.List.of()
                : systemScopeService.rollupSystemKeys(principal);
        java.util.Map<String, java.util.List<String>> effectiveByPerm = systemScopeService == null || principal == null
                ? java.util.Map.of()
                : systemScopeService.effectiveSystemsByPermission(principal);
        java.util.Map<String, java.util.List<String>> rollupByPerm = systemScopeService == null || principal == null
                ? java.util.Map.of()
                : systemScopeService.rollupSystemsByPermission(principal);
        Long accessRev = systemScopeService == null ? null : systemScopeService.currentAccessRevision();
        Long rollupRev = systemScopeService == null ? null : systemScopeService.currentRollupRevision();
        return ApiResponse.ok(AuthUserResponse.from(principal,
                settingsService.getFeatureFlags(),
                systemScopeService == null ? new SystemScopeView(java.util.List.of(), null)
                        : systemScopeService.snapshot(principal),
                names,
                rollup,
                effectiveByPerm,
                rollupByPerm,
                accessRev,
                rollupRev));
    }

    @PostMapping("/change-password")
    public ResponseEntity<ApiResponse<?>> changePassword(
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            @RequestBody ChangePasswordRequest request,
            HttpServletRequest httpRequest) {
        try {
            sessionService.changePassword(principal, request.oldPassword(), request.newPassword(), httpRequest);
            return ResponseEntity.ok(ApiResponse.ok(Map.of("changed", true)));
        } catch (IllegalArgumentException ex) {
            // Deliberately do not echo which password rule failed or any
            // supplied secret into the response or logs.
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(400001, "PASSWORD_CHANGE_INVALID"));
        }
    }

    /** Explicitly keep logout POST-only; the actual POST is handled by LogoutFilter. */
    @GetMapping("/logout")
    public ResponseEntity<ApiResponse<?>> getLogoutIsNotAllowed() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(ApiResponse.error(405001, "METHOD_NOT_ALLOWED"));
    }
}
