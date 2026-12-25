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
    private SecurityAuditService securityAuditService;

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

    @Autowired(required = false)
    void setSecurityAuditService(SecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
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

    /**
     * Computes the union of effective systems across ONLY the explicitly listed permission codes (R3).
     * Never falls back to unrelated permissions held by the caller.
     */
    public Set<String> visibleSystemKeysForAnyPermission(CurrentUserPrincipal principal,
                                                         java.util.Collection<String> permissionCodes) {
        if (principal == null || permissionCodes == null || permissionCodes.isEmpty()) {
            return Set.of();
        }
        if (pairedAccessService != null) {
            PairedAccessService.EffectiveAccessResolution resolution = pairedAccessService.resolve(principal);
            java.util.TreeSet<String> union = new java.util.TreeSet<>();
            for (String perm : permissionCodes) {
                if (perm != null && !perm.isBlank()) {
                    union.addAll(resolution.systemsForPermission(perm.trim()));
                }
            }
            return Set.copyOf(union);
        }
        return visibleSystemKeys(principal.getUserId(), principal.getRoleCodes());
    }

    /** Per-endpoint multi-authority contract: narrows strictly to the listed permissions (R3). */
    public List<String> requireReadableSystemsForAnyPermission(String key,
                                                               java.util.Collection<String> permissionCodes,
                                                               CurrentUserPrincipal principal) {
        if (accessRevisionService != null) {
            accessRevisionService.currentAccessRevision();
        }
        Set<String> visible = visibleSystemKeysForAnyPermission(principal, permissionCodes);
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

    /**
     * Multi-system operation-aware scope resolution (Topic 87 §3.1, §4.1, §4.2).
     * Verifies revision availability (fail closed E03), checks paired (p, s) grants,
     * applies rollup filter only for AUTHORIZED_SET (allowing explicit selection of
     * rollup-excluded systems, B03), audits and uniformly refuses any unauthorized key (B05),
     * enforces SessionMigrationQueryGate when >1 system (A14), and computes scope/query revisions.
     */
    public SystemQueryScope resolveScope(
            SystemScopeRequestParser.ParsedScopeRequest parsed,
            String permissionCode,
            CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        Set<String> perms = (permissionCode == null || permissionCode.isBlank())
                ? Set.of()
                : Set.of(permissionCode);
        return resolveScopeForOperations(parsed, perms, principal, httpRequest);
    }

    /**
     * Composite-operation scope resolution: intersects effective systems across all required permissions
     * (e.g. dashboard requiring OBS_DASHBOARD_READ ∩ OBS_METRICS_READ).
     */
    public SystemQueryScope resolveScopeForOperations(
            SystemScopeRequestParser.ParsedScopeRequest parsed,
            Set<String> requiredPermissions,
            CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        SystemScopeRequestParser.ParsedScopeRequest effectiveParsed =
                parsed == null ? SystemScopeRequestParser.ParsedScopeRequest.authorizedSet() : parsed;

        // Fail closed if revision service is unavailable before any downstream work or cache lookup (E03).
        long accessRev = accessRevisionService == null ? 1L : accessRevisionService.currentAccessRevision();
        long rollupRev = accessRevisionService == null ? 1L : accessRevisionService.currentRollupRevision();

        Set<String> normalizedPerms = new java.util.TreeSet<>();
        if (requiredPermissions != null) {
            for (String p : requiredPermissions) {
                if (p != null && !p.isBlank()) {
                    normalizedPerms.add(p.trim());
                }
            }
        }

        Set<String> visible;
        if (normalizedPerms.isEmpty()) {
            visible = visibleSystemKeys(principal);
        } else {
            visible = null;
            for (String perm : normalizedPerms) {
                Set<String> permSystems = visibleSystemKeys(principal, perm);
                if (visible == null) {
                    visible = new LinkedHashSet<>(permSystems);
                } else {
                    visible.retainAll(permSystems);
                }
            }
            if (visible == null) {
                visible = Set.of();
            }
        }

        List<String> applied;
        if (effectiveParsed.kind() == SystemScopeRequestParser.ScopeSelectionKind.AUTHORIZED_SET) {
            List<String> sortedVisible = visible.stream().sorted().toList();
            applied = withoutSystemsExcludedFromAll(sortedVisible);
            if (applied.isEmpty()) {
                throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
            }
        } else {
            List<String> requested = effectiveParsed.requestedKeys();
            if (requested.isEmpty()) {
                throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
            }
            for (String key : requested) {
                if (!visible.contains(key)) {
                    auditScopeDenied(principal, httpRequest, key, String.join(",", normalizedPerms));
                    throw new org.springframework.security.access.AccessDeniedException("SYSTEM_SCOPE_FORBIDDEN");
                }
            }
            applied = requested.stream().sorted().distinct().toList();
        }

        if (applied.size() > 1) {
            if (migrationGate == null) {
                throw new org.springframework.security.access.AccessDeniedException("SESSION_IDENTITY_MIGRATION_NOT_READY");
            }
            migrationGate.requireReady(applied);
        }

        String operationLabel = String.join(",", normalizedPerms);
        String scopeRevision = revisionOf(List.of(
                operationLabel,
                String.valueOf(accessRev),
                String.valueOf(rollupRev),
                String.join(",", applied)));
        String queryRevision = "a" + accessRev + ":r" + rollupRev;

        return new SystemQueryScope(
                effectiveParsed.legacySingleKey(),
                effectiveParsed.requestedKeys(),
                new LinkedHashSet<>(applied),
                effectiveParsed.kind().name(),
                operationLabel,
                accessRev,
                rollupRev,
                scopeRevision,
                queryRevision);
    }

    private void auditScopeDenied(CurrentUserPrincipal principal,
                                  jakarta.servlet.http.HttpServletRequest httpRequest,
                                  String deniedSystemKey,
                                  String operation) {
        if (securityAuditService == null || principal == null) {
            return;
        }
        try {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("deniedSystemKey", deniedSystemKey);
            details.put("reason", "SYSTEM_SCOPE_FORBIDDEN");
            if (operation != null && !operation.isBlank()) {
                details.put("operation", operation);
            }
            securityAuditService.record(principal, "SYSTEM_SCOPE_DENIED", "SYSTEM_SCOPE",
                    deniedSystemKey, "DENIED", details, httpRequest);
        } catch (RuntimeException ignored) {
            // Audit failure must never turn a 403 refusal into 500.
        }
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

    public Set<String> visibleSystemKeys(AuthUser user, String permissionCode) {
        if (user == null || user.getId() == null) {
            return Set.of();
        }
        if (pairedAccessService != null) {
            return pairedAccessService.resolveEntity(user).systemsForPermission(permissionCode);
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
