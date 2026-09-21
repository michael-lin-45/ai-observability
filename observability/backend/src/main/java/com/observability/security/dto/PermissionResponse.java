package com.observability.security.dto;

import com.observability.model.AuthPermission;

public record PermissionResponse(
        String code,
        String name,
        String permissionGroup,
        String description,
        Integer displayOrder) {

    public static PermissionResponse from(AuthPermission permission) {
        return new PermissionResponse(permission.getCode(), permission.getName(), permission.getPermissionGroup(),
                permission.getDescription(), permission.getDisplayOrder());
    }
}
