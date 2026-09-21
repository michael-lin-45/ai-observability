package com.observability.security.dto;

import com.observability.model.AuthUser;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/** DTO deliberately excludes password, lock counters, lock timestamps and Session data. */
public record UserAdminResponse(
        Long id,
        String username,
        String displayName,
        boolean enabled,
        boolean locked,
        boolean mustChangePassword,
        Instant lastLoginAt,
        Instant passwordChangedAt,
        long authVersion,
        long version,
        List<String> roles) {

    public static UserAdminResponse from(AuthUser user) {
        List<String> roles = user.getRoles() == null ? List.of() : user.getRoles().stream()
                .map(role -> role.getCode())
                .sorted(Comparator.nullsLast(String::compareTo))
                .toList();
        return new UserAdminResponse(user.getId(), user.getUsername(), user.getDisplayName(),
                user.isEnabled(), user.getLockedUntil() != null && user.getLockedUntil().isAfter(Instant.now()),
                user.isMustChangePassword(), user.getLastLoginAt(),
                user.getPasswordChangedAt(), user.getAuthVersion(), user.getVersion(), roles);
    }
}
