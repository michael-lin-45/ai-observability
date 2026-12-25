package com.observability.security;

import com.observability.dto.ApiResponse;
import com.observability.security.dto.PageResponse;
import com.observability.security.dto.PasswordResetRequest;
import com.observability.security.dto.UserAdminResponse;
import com.observability.security.dto.UserCreateRequest;
import com.observability.security.dto.UserEffectiveAccessResponse;
import com.observability.security.dto.UserLegacyMigrateToRoleRequest;
import com.observability.security.dto.UserPatchRequest;
import com.observability.security.dto.UserRolesRequest;
import com.observability.security.dto.UserScopePairRequest;
import com.observability.security.dto.UserUnlockRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** User administration endpoints; authorization is enforced by the FilterChain. */
@RestController
@RequestMapping("/api/v1/security/users")
public class UserAdminController {

    private final UserAdminService service;
    private UserAccessService userAccessService;

    public UserAdminController(UserAdminService service) {
        this.service = service;
    }

    @Autowired(required = false)
    void setUserAccessService(UserAccessService userAccessService) {
        this.userAccessService = userAccessService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('OBS_USER_READ')")
    public ApiResponse<PageResponse<UserAdminResponse>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String username,
            @RequestParam(required = false) Boolean enabled) {
        return ApiResponse.ok(service.listUsers(page, size, username, enabled));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('OBS_USER_WRITE')")
    public ApiResponse<UserAdminResponse> create(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @RequestBody UserCreateRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(service.createUser(actor, request, httpRequest));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('OBS_USER_WRITE')")
    public ApiResponse<UserAdminResponse> update(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody UserPatchRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(service.updateUser(actor, id, request, httpRequest));
    }

    @PutMapping("/{id}/roles")
    @PreAuthorize("hasAuthority('OBS_USER_WRITE')")
    public ApiResponse<UserAdminResponse> replaceRoles(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody UserRolesRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(service.replaceRoles(actor, id, request, httpRequest));
    }

    @PostMapping("/{id}/reset-password")
    @PreAuthorize("hasAuthority('OBS_USER_WRITE')")
    public ApiResponse<UserAdminResponse> resetPassword(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody PasswordResetRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(service.resetPassword(actor, id, request, httpRequest));
    }

    @PostMapping("/{id}/unlock")
    @PreAuthorize("hasAuthority('OBS_USER_WRITE')")
    public ApiResponse<UserAdminResponse> unlock(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody UserUnlockRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(service.unlockUser(actor, id, request, httpRequest));
    }

    @GetMapping("/{id}/effective-access")
    @PreAuthorize("hasAnyAuthority('OBS_ROLE_READ', 'OBS_USER_READ')")
    public ApiResponse<UserEffectiveAccessResponse> effectiveAccess(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id) {
        return ApiResponse.ok(userAccessService.getEffectiveAccess(actor, id));
    }

    @PostMapping("/{id}/scope-pairs")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<UserEffectiveAccessResponse> grantScopePair(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody UserScopePairRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(userAccessService.grantUserScopePair(actor, id, request, httpRequest));
    }

    @DeleteMapping("/{id}/scope-pairs")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<UserEffectiveAccessResponse> revokeScopePair(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestParam String permissionCode,
            @RequestParam String systemKey,
            @RequestParam(required = false) String sourceKind,
            @RequestParam(required = false) String sourceId,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(userAccessService.revokeUserScopePair(
                actor, id, permissionCode, systemKey, sourceKind, sourceId, httpRequest));
    }

    @PostMapping("/{id}/migrate-legacy-to-role")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE') and hasAuthority('OBS_USER_WRITE')")
    public ApiResponse<UserEffectiveAccessResponse> migrateLegacyToRole(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody UserLegacyMigrateToRoleRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(userAccessService.migrateLegacyToRole(actor, id, request, httpRequest));
    }
}
