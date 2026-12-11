package com.observability.security;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.UserSystemScopeRepository;
import org.springframework.stereotype.Service;

/** Which systems an account may query; resolved server-side, never widened by request parameters (§N.2.1). */
@Service
public class SystemScopeService {

    /** Only this role bypasses per-account grants; every other role needs an explicit grant row. */
    public static final String ADMIN_ROLE = "SUPER_ADMIN";

    private final UserSystemScopeRepository scopeRepository;
    private final SystemDirectory systemDirectory;
    private final com.observability.session.SessionMigrationQueryGate migrationGate;
    private com.observability.service.SettingsService settingsService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSettingsService(com.observability.service.SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    public SystemScopeService(UserSystemScopeRepository scopeRepository, SystemDirectory systemDirectory) {
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
        this.migrationGate = null;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SystemScopeService(UserSystemScopeRepository scopeRepository, SystemDirectory systemDirectory,
                              org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
        this.migrationGate = new com.observability.session.SessionMigrationQueryGate(jdbcTemplate);
    }

    public Set<String> visibleSystemKeys(CurrentUserPrincipal principal) {
        return principal == null
                ? Set.of()
                : visibleSystemKeys(principal.getUserId(), principal.getRoleCodes());
    }

    public SystemScopeView snapshot(CurrentUserPrincipal principal) {
        java.util.List<String> keys = visibleSystemKeys(principal).stream().sorted().toList();
        return new SystemScopeView(keys, revisionOf(keys));
    }

    /**
     * Canonical-JSON SHA-256 of a sorted key list. Single hashing rule shared by the auth/me
     * revision and the insight scope fingerprint so both change together when grants change.
     */
    public static String revisionOf(java.util.List<String> sortedKeys) {
        java.util.List<String> keys = sortedKeys == null ? java.util.List.of() : sortedKeys;
        try {
            byte[] canonical = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(keys);
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Cannot encode system scope revision", impossible);
        }
    }

    /** Human list/aggregate contract: a missing grant is a refusal, never a measured empty result. */
    public java.util.List<String> requireReadableSystems(String key, CurrentUserPrincipal principal) {
        java.util.List<String> readable=new SystemQueryScope(key,visibleSystemKeys(principal)).readableSystemKeys();
        if (key == null || key.isBlank()) {
            readable = withoutSystemsExcludedFromAll(readable);
        }
        if(readable.isEmpty()) throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        if (readable.size() > 1) {
            if (migrationGate == null) throw new org.springframework.security.access.AccessDeniedException("SESSION_IDENTITY_MIGRATION_NOT_READY");
            migrationGate.requireReady(readable);
        }
        return readable;
    }

    public Set<String> visibleSystemKeys(AuthUser user) {
        if (user == null || user.getId() == null) {
            return Set.of();
        }
        Set<String> roleCodes = user.getRoles() == null ? Set.of() : user.getRoles().stream()
                .map(AuthRole::getCode)
                .collect(Collectors.toSet());
        return visibleSystemKeys(user.getId(), roleCodes);
    }

    private Set<String> visibleSystemKeys(Long userId, Set<String> roleCodes) {
        Set<String> registered = systemDirectory.systems().stream()
                .map(RegisteredSystem::systemKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (userId == null) {
            return Set.of();
        }
        if (roleCodes != null && roleCodes.contains(ADMIN_ROLE)) {
            return Set.copyOf(registered);
        }
        return scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .map(ObsUserSystemScope::getSystemKey)
                .filter(registered::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private java.util.List<String> withoutSystemsExcludedFromAll(java.util.List<String> readable) {
        if (settingsService == null || readable == null || readable.isEmpty()) {
            return readable;
        }
        java.util.Set<String> excluded = settingsService.excludedFromAll();
        if (excluded.isEmpty()) {
            return readable;
        }
        return readable.stream().filter(key -> !excluded.contains(key)).toList();
    }

    /** Systems included when the caller asks for every authorized system. */
    public java.util.List<String> rollupSystemKeys(CurrentUserPrincipal principal) {
        java.util.List<String> visible = visibleSystemKeys(principal).stream().sorted().toList();
        return withoutSystemsExcludedFromAll(visible);
    }
}
