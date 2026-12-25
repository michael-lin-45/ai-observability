package com.observability.security;

import com.observability.dto.ApiResponse;
import com.observability.security.dto.PageResponse;
import com.observability.security.dto.PermissionResponse;
import com.observability.security.dto.RoleAccessCommitRequest;
import com.observability.security.dto.RoleAccessPreviewRequest;
import com.observability.security.dto.RoleAccessPreviewResponse;
import com.observability.security.dto.RoleCreateRequest;
import com.observability.security.dto.RolePermissionsRequest;
import com.observability.security.dto.RoleResponse;
import com.observability.security.dto.RoleUpdateRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Role and fixed permission catalog administration endpoints. */
@RestController
@RequestMapping("/api/v1/security")
public class RoleAdminController {

    private final RoleAdminService service;
    private RoleAccessService roleAccessService;
    private com.observability.ingest.SystemDirectory systemDirectory;
    private com.observability.ingest.ObsSystemRepository obsSystemRepository;
    private com.observability.service.SettingsService settingsService;
    private SystemScopeService systemScopeService;

    public RoleAdminController(RoleAdminService service) {
        this.service = service;
    }

    @Autowired(required = false)
    void setSystemScopeService(SystemScopeService systemScopeService) {
        this.systemScopeService = systemScopeService;
    }

    @Autowired(required = false)
    void setRoleAccessService(RoleAccessService roleAccessService) {
        this.roleAccessService = roleAccessService;
    }

    @Autowired(required = false)
    void setSystemDirectory(com.observability.ingest.SystemDirectory systemDirectory) {
        this.systemDirectory = systemDirectory;
    }

    @Autowired(required = false)
    void setObsSystemRepository(com.observability.ingest.ObsSystemRepository obsSystemRepository) {
        this.obsSystemRepository = obsSystemRepository;
    }

    @Autowired(required = false)
    void setSettingsService(com.observability.service.SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @GetMapping("/systems")
    @PreAuthorize("hasAnyAuthority('OBS_ROLE_READ', 'OBS_USER_READ')")
    public ApiResponse<List<java.util.Map<String, Object>>> systems(
            @AuthenticationPrincipal CurrentUserPrincipal actor) {
        if (systemDirectory == null) {
            return ApiResponse.ok(List.of());
        }
        java.util.Set<String> allowed = (systemScopeService != null && actor != null)
                ? systemScopeService.visibleSystemKeysForAnyPermission(
                        actor, List.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_USER_READ))
                : null;
        java.util.Map<String, String> displayNames = new java.util.LinkedHashMap<>();
        if (obsSystemRepository != null) {
            obsSystemRepository.findAll().forEach(row -> {
                if (row.getSystemKey() != null && row.getDisplayName() != null && !row.getDisplayName().isBlank()) {
                    displayNames.put(row.getSystemKey(), row.getDisplayName());
                }
            });
        }
        List<java.util.Map<String, Object>> result = systemDirectory.systems().stream()
                .filter(sys -> sys.status() == null || "ACTIVE".equalsIgnoreCase(sys.status()))
                .filter(sys -> allowed == null || allowed.contains(sys.systemKey()))
                .sorted(java.util.Comparator.comparing(com.observability.ingest.RegisteredSystem::systemKey))
                .map(sys -> {
                    java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
                    item.put("systemKey", sys.systemKey());
                    item.put("displayName", displayNames.getOrDefault(sys.systemKey(), sys.systemKey()));
                    item.put("status", sys.status() == null ? "ACTIVE" : sys.status());
                    item.put("includedInAll", settingsService == null || settingsService.isIncludedInAll(sys.systemKey()));
                    return item;
                })
                .toList();
        return ApiResponse.ok(result);
    }

    @GetMapping("/permissions")
    @PreAuthorize("hasAuthority('OBS_ROLE_READ')")
    public ApiResponse<List<PermissionResponse>> permissions() {
        return ApiResponse.ok(service.listPermissions());
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('OBS_ROLE_READ')")
    public ApiResponse<PageResponse<RoleResponse>> roles(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String code) {
        return ApiResponse.ok(service.listRoles(actor, page, size, code));
    }

    @PostMapping("/roles")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<RoleResponse> create(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @RequestBody RoleCreateRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(service.createRole(actor, request, httpRequest));
    }

    @PutMapping("/roles/{id}")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<RoleResponse> update(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody RoleUpdateRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(service.updateRole(actor, id, request, httpRequest));
    }

    @DeleteMapping("/roles/{id}")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<Void> delete(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestParam Long version,
            HttpServletRequest httpRequest) {
        service.deleteRole(actor, id, version, httpRequest);
        return ApiResponse.ok(null);
    }

    @PutMapping("/roles/{id}/permissions")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<RoleResponse> updatePermissions(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody RolePermissionsRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(service.updatePermissions(actor, id, request, httpRequest));
    }

    @PostMapping("/roles/{id}/access-preview")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<RoleAccessPreviewResponse> previewAccess(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody RoleAccessPreviewRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(roleAccessService.previewAccess(actor, id, request, httpRequest));
    }

    @PutMapping("/roles/{id}/access")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<RoleResponse> commitAccess(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody RoleAccessCommitRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(roleAccessService.commitAccess(actor, id, request, httpRequest));
    }
}
