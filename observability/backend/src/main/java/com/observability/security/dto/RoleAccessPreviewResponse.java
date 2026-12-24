package com.observability.security.dto;

import java.time.Instant;
import java.util.List;

public record RoleAccessPreviewResponse(
        String previewId,
        Long roleId,
        String roleCode,
        long expectedRevision,
        long accessRevision,
        int affectedUserCount,
        List<AccessPairDto> addedPairs,
        List<AccessPairDto> removedPairs,
        List<RemainingSourceImpact> remainingSources,
        Instant expiresAt) {

    public record AccessPairDto(String permissionCode, String systemKey) {
    }

    public record RemainingSourceImpact(
            Long userId,
            String permissionCode,
            String systemKey,
            List<AccessSourceDto> remainingSources) {
    }
}
