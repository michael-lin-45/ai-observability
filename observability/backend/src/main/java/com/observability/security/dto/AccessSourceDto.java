package com.observability.security.dto;

public record AccessSourceDto(
        String sourceKind,
        String sourceId,
        Long sourceRoleId,
        String sourceRoleCode,
        String approvalRef) {
}
