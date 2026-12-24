package com.observability.security.dto;

import java.util.List;

public record RoleAccessPreviewRequest(
        List<String> permissionCodes,
        List<String> systemKeys,
        Long templateId,
        Integer priority,
        Long expectedRevision) {
}
