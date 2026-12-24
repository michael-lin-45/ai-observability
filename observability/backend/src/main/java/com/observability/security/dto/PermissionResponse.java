package com.observability.security.dto;

import com.observability.model.AuthPermission;
import com.observability.security.PermissionCatalogMetadata;

public record PermissionResponse(
        String code,
        String name,
        String permissionGroup,
        String description,
        Integer displayOrder,
        String nameZh,
        String nameEn,
        String descriptionZh,
        String descriptionEn,
        String groupNameZh,
        String groupNameEn,
        boolean sensitive,
        boolean explicitOnly) {

    public PermissionResponse(String code, String name, String permissionGroup,
                              String description, Integer displayOrder) {
        this(code, name, permissionGroup, description, displayOrder,
                PermissionCatalogMetadata.of(code).nameZh(),
                PermissionCatalogMetadata.of(code).nameEn(),
                PermissionCatalogMetadata.of(code).descriptionZh(),
                PermissionCatalogMetadata.of(code).descriptionEn(),
                PermissionCatalogMetadata.of(code).groupNameZh(),
                PermissionCatalogMetadata.of(code).groupNameEn(),
                PermissionCatalogMetadata.of(code).sensitive(),
                PermissionCatalogMetadata.of(code).explicitOnly());
    }

    public static PermissionResponse from(AuthPermission permission) {
        PermissionCatalogMetadata.Entry meta = PermissionCatalogMetadata.of(permission.getCode());
        return new PermissionResponse(
                permission.getCode(),
                permission.getName(),
                permission.getPermissionGroup(),
                permission.getDescription(),
                permission.getDisplayOrder(),
                meta.nameZh(),
                meta.nameEn(),
                meta.descriptionZh(),
                meta.descriptionEn(),
                meta.groupNameZh(),
                meta.groupNameEn(),
                meta.sensitive(),
                meta.explicitOnly());
    }
}
