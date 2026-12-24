package com.observability.security;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.UserSystemScopeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Which systems an account may query; resolved server-side, never widened by request parameters (§N.2.1, Topic 87 §3.1). */
@Service
public class SystemScopeService {

    /** Only this role bypasses per-account grants; every other role needs an explicit grant row. */
    public static final String ADMIN_ROLE = "SUPER_ADMIN";

    private final UserSystemScopeRepository scopeRepository;
    private final SystemDirectory systemDirectory;
    private final com.observability.session.SessionMigrationQueryGate migrationGate;
    private com.observability.service.SettingsService settingsService;
    private PairedAccessService pairedAccessService;
    private AccessRevisionService accessRevisionService;

    @Autowired(required = false)
    void setSettingsService(com.observability.service.SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @Autowired(required = false)
    void setPairedAccessService(PairedAccessService pairedAccessService) {
        this.pairedAccessService = pairedAccessService;
    }

    @Autowired(required = false)
    void setAccessRevisionService(AccessRevisionService accessRevisionService) {
        this.accessRevisionService = accessRevisionService;
    }

    public SystemScopeService(UserSystemScopeRepository scopeRepository, SystemDirectory systemDirectory) {
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
        this.migrationGate = null;
    }

    @Autowired
    public SystemScopeService(UserSystemScopeRepository scopeRepository, SystemDirectory systemDirectory,
                              org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
        this.migrationGate = new com.observability.session.SessionMigrationQueryGate(jdbcTemplate);
    }

    public Set<String> visibleSystemKeys(CurrentUserPrincipal principal) {
        if (principal == null) {
            return Set.of();
        }
        if (pairedAccessService != null) {
            return pairedAccessService.visibleSystemsUnion(principal);
        }
        return visibleSystemKeys(principal.getUserId(), principal.getRoleCodes());
    }

    public Set<String> visibleSystemKeys(CurrentUserPrincipal principal, String permissionCode) {
        if (principal == null) {
            return Set.of();
        }
        if (pairedAccessService != null) {
            return pairedAccessService.effectiveSystemsForPermission(principal, permissionCode);
        }
        return visibleSystemKeys(principal.getUserId(), principal.getRoleCodes());
    }

    public Map<String, List<String>> effectiveSystemsByPermission(CurrentUserPrincipal principal) {
        if (principal == null) {
            return Map.of();
        }
        if (pairedAccessService != null) {
            return pairedAccessService.resolve(principal).systemsByPermission();
        }
        List<String> keys = visibleSystemKeys(principal).stream().sorted().toList();
        Map<String, List<String>> fallback = new TreeMap<>();
        for (String perm : principal.getPermissionCodes()) {
            fallback.put(perm, keys);
        }
        return Map.copyOf(fallback);
    }

    public Map<String, List<String>> rollupSystemsByPermission(CurrentUserPrincipal principal) {
        Map<String, List<String>> effective = effectiveSystemsByPermission(principal);
        Map<String, List<String>> rollup = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : effective.entrySet()) {
            rollup.put(entry.getKey(), withoutSystemsExcludedFromAll(entry.getValue()));
        }
        return Map.copyOf(rollup);
    }

    public long currentAccessRevision() {
        return accessRevisionService == null ? 1L : accessRevisionService.currentAccessRevision();
    }

    public long currentRollupRevision() {
        return accessRevisionService == null ? 1L : accessRevisionService.currentRollupRevision();
    }

    public SystemScopeView snapshot(CurrentUserPrincipal principal) {
        List<String> keys = visibleSystemKeys(principal).stream().sorted().toList();
        if (pairedAccessService != null && accessRevisionService != null) {
            long accessRev = accessRevisionService.currentAccessRevision();
            long rollupRev = accessRevisionService.currentRollupRevision();
            Map<String, List<String>> effectiveByPerm = effectiveSystemsByPermission(principal);
            return new SystemScopeView(keys, revisionOf(keys, effectiveByPerm, accessRev, rollupRev));
        }
        return new SystemScopeView(keys, revisionOf(keys));
    }

    /**
     * Canonical-JSON SHA-256 of a sorted key list. Retained for legacy/insight callers.
     */
    public static String revisionOf(List<String> sortedKeys) {
        List<String> keys = sortedKeys == null ? List.of() : sortedKeys;
        try {
            byte[] canonical = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(keys);
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Cannot encode system scope revision", impossible);
        }
    }

    /**
     * Canonical-JSON SHA-256 incorporating visible systems, per-permission effective pairs,
     * access revision, and rollup revision so any grant or rollup change invalidates cached views.
     */
    public static String revisionOf(List<String> sortedKeys,
                                    Map<String, List<String>> effectiveByPermission,
                                    long accessRevision,
                                    long rollupRevision) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("keys", sortedKeys == null ? List.of() : sortedKeys);
        payload.put("pairs", effectiveByPermission == null ? Map.of() : new TreeMap<>(effectiveByPermission));
        payload.put("accessRevision", accessRevision);
        payload.put("rollupRevision", rollupRevision);
        try {
            byte[] canonical = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(payload);
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Cannot encode system scope revision", impossible);
        }
    }

    /** Human list/aggregate contract: a missing grant is a refusal, never a measured empty result. */
    public List<String> requireReadableSystems(String key, CurrentUserPrincipal principal) {
        return requireReadableSystems(key, null, principal);
    }

    /** Per-operation human list/aggregate contract (Topic 87 §3.1). */
    public List<String> requireReadableSystems(String key, String permissionCode, CurrentUserPrincipal principal) {
        if (accessRevisionService != null) {
            // Fail closed if the revision service is unavailable (E03).
            accessRevisionService.currentAccessRevision();
        }
        Set<String> visible = (permissionCode != null && !permissionCode.isBlank())
                ? visibleSystemKeys(principal, permissionCode)
                : visibleSystemKeys(principal);
        List<String> readable = new SystemQueryScope(key, visible).readableSystemKeys();
        if (key == null || key.isBlank()) {
            readable = withoutSystemsExcludedFromAll(readable);
        }
        if (readable.isEmpty()) {
            throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        if (readable.size() > 1) {
            if (migrationGate == null) {
                throw new org.springframework.security.access.AccessDeniedException("SESSION_IDENTITY_MIGRATION_NOT_READY");
            }
            migrationGate.requireReady(readable);
        }
        return readable;
    }

    public Set<String> visibleSystemKeys(AuthUser user) {
        if (user == null || user.getId() == null) {
            return Set.of();
        }
        if (pairedAccessService != null) {
            return pairedAccessService.resolveEntity(user).visibleSystemsUnion();
        }
        Set<String> roleCodes = user.getRoles() == null ? Set.of() : user.getRoles().stream()
                .map(AuthRole::getCode)
                .collect(Collectors.toSet());
        return visibleSystemKeys(user.getId(), roleCodes);
    }

    private Set<String> visibleSystemKeys(Long userId, Set<String> roleCodes) {
        Set<String> registered = systemDirectory.systems().stream()
                .filter(s -> s.status() == null || "ACTIVE".equalsIgnoreCase(s.status()))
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

    private List<String> withoutSystemsExcludedFromAll(List<String> readable) {
        if (settingsService == null || readable == null || readable.isEmpty()) {
            return readable;
        }
        return readable.stream().filter(settingsService::isIncludedInAll).toList();
    }

    /** Systems included when the caller asks for every authorized system. */
    public List<String> rollupSystemKeys(CurrentUserPrincipal principal) {
        List<String> visible = visibleSystemKeys(principal).stream().sorted().toList();
        return withoutSystemsExcludedFromAll(visible);
    }
}
