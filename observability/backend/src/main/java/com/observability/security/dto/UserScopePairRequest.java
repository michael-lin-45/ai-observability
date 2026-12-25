package com.observability.security.dto;

public record UserScopePairRequest(
        String permissionCode,
        String systemKey,
        String approvalRef) {
}
