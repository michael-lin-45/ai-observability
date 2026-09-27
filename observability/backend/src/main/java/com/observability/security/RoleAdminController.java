package com.observability.security;

import com.observability.dto.ApiResponse;
import com.observability.security.dto.PageResponse;
import com.observability.security.dto.PermissionResponse;
import com.observability.security.dto.RoleCreateRequest;
import com.observability.security.dto.RolePermissionsRequest;
import com.observability.security.dto.RoleResponse;
import com.observability.security.dto.RoleUpdateRequest;
import jakarta.servlet.http.HttpServletRequest;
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

    public RoleAdminController(RoleAdminService service) {
        this.service = service;
    }

    @GetMapping("/permissions")
    @PreAuthorize("hasAuthority('OBS_ROLE_READ')")
    public ApiResponse<List<PermissionResponse>> permissions() {
        return ApiResponse.ok(service.listPermissions());
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('OBS_ROLE_READ')")
    public ApiResponse<PageResponse<RoleResponse>> roles(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String code) {
        return ApiResponse.ok(service.listRoles(page, size, code));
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
}
