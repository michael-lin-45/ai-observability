package com.observability.security.dto;

import java.util.List;
import java.util.Map;

public record UserEffectiveAccessResponse(
        Long userId,
        String username,
        String displayName,
        boolean enabled,
        boolean isSuperAdmin,
        long accessRevision,
        long rollupRevision,
        List<String> roleCodes,
        List<String> permissions,
        Map<String, List<String>> effectiveSystemsByPermission,
        Map<String, List<String>> systemsByPermission,
        List<EffectivePairEntry> pairs,
        List<EffectivePairEntry> effectivePairs,
        List<String> legacyDirectSystems) {

    public UserEffectiveAccessResponse(
            Long userId,
            String username,
            boolean enabled,
            long accessRevision,
            long rollupRevision,
            List<String> roleCodes,
            Map<String, List<String>> effectiveSystemsByPermission,
            List<EffectivePairEntry> pairs) {
        this(userId, username, username, enabled,
                roleCodes != null && roleCodes.contains("SUPER_ADMIN"),
                accessRevision, rollupRevision, roleCodes,
                effectiveSystemsByPermission == null ? List.of() : effectiveSystemsByPermission.keySet().stream().sorted().toList(),
                effectiveSystemsByPermission, effectiveSystemsByPermission,
                pairs, pairs, List.of());
    }

    public record EffectivePairEntry(
            String permissionCode,
            String systemKey,
            List<AccessSourceDto> sources) {
    }
}
