package com.observability.security.dto;

import java.util.List;

public record RoleAccessCommitRequest(
        List<String> permissionCodes,
        List<String> systemKeys,
        Long templateId,
        Integer priority,
        String previewId,
        Long expectedRevision,
        String requestId) {
}
