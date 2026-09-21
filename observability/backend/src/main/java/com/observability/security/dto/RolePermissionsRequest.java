package com.observability.security.dto;

import java.util.List;

public record RolePermissionsRequest(List<String> permissionCodes, Long version) {
}
