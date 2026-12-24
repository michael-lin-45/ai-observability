package com.observability.security.dto;

import com.observability.model.AuthRole;

import java.util.Comparator;
import java.util.List;

public record RoleResponse(
        Long id,
        String code,
        String name,
        String description,
        boolean systemRole,
        long version,
        List<String> permissions,
        long userCount,
        int permissionCount,
        List<String> systemKeys,
        Long accessRevision,
        Long dashboardTemplateId,
        String dashboardTemplateCode,
        Integer dashboardTemplatePriority) {

    public RoleResponse(Long id, String code, String name, String description,
                        boolean systemRole, long version, List<String> permissions,
                        long userCount, int permissionCount) {
        this(id, code, name, description, systemRole, version, permissions,
                userCount, permissionCount, List.of(), null, null, null, null);
    }

    public RoleResponse(Long id, String code, String name, String description,
                        boolean systemRole, long version, List<String> permissions,
                        long userCount, int permissionCount, List<String> systemKeys,
                        Long accessRevision) {
        this(id, code, name, description, systemRole, version, permissions,
                userCount, permissionCount, systemKeys, accessRevision, null, null, null);
    }

    public static RoleResponse from(AuthRole role) {
        return from(role, 0, List.of(), null, null, null, null);
    }

    public static RoleResponse from(AuthRole role, long userCount) {
        return from(role, userCount, List.of(), null, null, null, null);
    }

    public static RoleResponse from(AuthRole role, long userCount, List<String> systemKeys, Long accessRevision) {
        return from(role, userCount, systemKeys, accessRevision, null, null, null);
    }

    public static RoleResponse from(AuthRole role, long userCount, List<String> systemKeys, Long accessRevision,
                                    Long dashboardTemplateId, String dashboardTemplateCode,
                                    Integer dashboardTemplatePriority) {
        List<String> permissions = role.getPermissions() == null ? List.of() : role.getPermissions().stream()
                .map(permission -> permission.getCode())
                .sorted(Comparator.nullsLast(String::compareTo))
                .toList();
        List<String> sortedSystems = systemKeys == null ? List.of()
                : systemKeys.stream().sorted().distinct().toList();
        return new RoleResponse(role.getId(), role.getCode(), role.getName(), role.getDescription(),
                role.isSystemRole(), role.getVersion(), permissions, userCount, permissions.size(),
                sortedSystems, accessRevision, dashboardTemplateId, dashboardTemplateCode, dashboardTemplatePriority);
    }
}
