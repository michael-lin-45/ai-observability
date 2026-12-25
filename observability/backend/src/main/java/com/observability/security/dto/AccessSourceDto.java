package com.observability.security.dto;

public record AccessSourceDto(
        String sourceKind,
        String sourceId,
        Long sourceRoleId,
        String sourceRoleCode,
        String approvalRef,
        boolean revocable) {

    public AccessSourceDto(
            String sourceKind,
            String sourceId,
            Long sourceRoleId,
            String sourceRoleCode,
            String approvalRef) {
        this(sourceKind, sourceId, sourceRoleId, sourceRoleCode, approvalRef, false);
    }
}
