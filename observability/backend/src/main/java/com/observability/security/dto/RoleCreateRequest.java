package com.observability.security.dto;

import java.util.List;

public record RoleCreateRequest(String code, String name, String description, List<String> permissionCodes) {
}
