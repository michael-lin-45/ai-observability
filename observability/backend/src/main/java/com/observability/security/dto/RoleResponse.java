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
        int permissionCount) {

    public static RoleResponse from(AuthRole role) {
        return from(role, 0);
    }

    public static RoleResponse from(AuthRole role, long userCount) {
        List<String> permissions = role.getPermissions() == null ? List.of() : role.getPermissions().stream()
                .map(permission -> permission.getCode())
                .sorted(Comparator.nullsLast(String::compareTo))
                .toList();
        return new RoleResponse(role.getId(), role.getCode(), role.getName(), role.getDescription(),
                role.isSystemRole(), role.getVersion(), permissions, userCount, permissions.size());
    }
}
