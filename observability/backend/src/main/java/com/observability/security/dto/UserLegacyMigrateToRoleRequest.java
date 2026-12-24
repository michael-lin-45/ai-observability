package com.observability.security.dto;

import java.util.List;

public record UserLegacyMigrateToRoleRequest(
        String roleCode,
        List<String> systemKeys,
        Long expectedUserVersion) {
}
