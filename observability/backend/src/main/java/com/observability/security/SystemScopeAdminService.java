package com.observability.security;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessMigration;
import com.observability.model.ObsUserScopePair;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AccessMigrationRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Explicit, reviewable writes to an account's visible systems, so default-deny can be lifted by an
 * operator instead of hand-edited SQL (design §N.2.1, residual L-6b). Reads still go through
 * {@link SystemScopeService}; nothing here widens a grant by request parameter.
 */
@Service
public class SystemScopeAdminService {

    private final UserSystemScopeRepository scopeRepository;
    private final SystemDirectory systemDirectory;
    private UserScopePairRepository userScopePairRepository;
    private AuthUserRepository userRepository;
    private AccessRevisionService accessRevisionService;
    private SecuritySessionService sessionService;
    private AccessMigrationRepository accessMigrationRepository;
    private RoleSystemScopeRepository roleSystemScopeRepository;

    @Autowired(required = false)
    void setUserScopePairRepository(UserScopePairRepository userScopePairRepository) {
        this.userScopePairRepository = userScopePairRepository;
    }

    @Autowired(required = false)
    void setUserRepository(AuthUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Autowired(required = false)
    void setAccessRevisionService(AccessRevisionService accessRevisionService) {
        this.accessRevisionService = accessRevisionService;
    }

    @Autowired(required = false)
    void setSessionService(SecuritySessionService sessionService) {
        this.sessionService = sessionService;
    }

    @Autowired(required = false)
    void setAccessMigrationRepository(AccessMigrationRepository accessMigrationRepository) {
        this.accessMigrationRepository = accessMigrationRepository;
    }

    @Autowired(required = false)
    void setRoleSystemScopeRepository(RoleSystemScopeRepository roleSystemScopeRepository) {
        this.roleSystemScopeRepository = roleSystemScopeRepository;
    }

    public SystemScopeAdminService(UserSystemScopeRepository scopeRepository, SystemDirectory systemDirectory) {
        this.scopeRepository = scopeRepository;
        this.systemDirectory = systemDirectory;
    }

    public List<String> grantedSystemKeys(Long userId) {
        requireUser(userId);
        // Post-cutover: project strictly from authoritative obs_user_scope_pair (ZERO read of obs_user_system_scope).
        if (isMigrationCompleted() && userScopePairRepository != null) {
            return userScopePairRepository.findByUserIdAndStatus(userId, ObsUserScopePair.STATUS_ACTIVE).stream()
                    .filter(pair -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())
                            || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(pair.getSourceKind()))
                    .map(ObsUserScopePair::getSystemKey)
                    .filter(key -> key != null && !key.isBlank() && !SystemScopeBootstrap.SEEDED_MARKER.equals(key))
                    .distinct()
                    .sorted()
                    .toList();
        }
        return scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .map(ObsUserSystemScope::getSystemKey)
                .filter(key -> !SystemScopeBootstrap.SEEDED_MARKER.equals(key))
                .toList();
    }

    /** Whether seeding already visited this account; revoking every grant must not undo this fact. */
    public boolean hasBeenSeeded(Long userId) {
        requireUser(userId);
        // Post-cutover: never touch obs_user_system_scope.
        if (isMigrationCompleted()) {
            return true;
        }
        return scopeRepository.existsByUserIdAndSystemKey(userId, SystemScopeBootstrap.SEEDED_MARKER);
    }

    @Transactional
    public void grant(Long userId, String systemKey, String grantedBy) {
        requireUser(userId);
        String key = systemKey == null ? "" : systemKey.trim();
        if (key.isEmpty() || !systemDirectory.isKnownSystemKey(key)) {
            throw new IllegalArgumentException("systemKey is not a registered system: " + systemKey);
        }

        boolean migrationCompleted = isMigrationCompleted();
        // Round 7 Pillar 1 (Fix N) & Round 8 Pillar A/B:
        // Always materialize legacy API grants as LEGACY_API_DIRECT whenever userRepository & userScopePairRepository
        // are wired (preserving @DataJpaTest compatibility when absent).
        // Post-cutover: obs_user_scope_pair is the SOLE authoritative fact — ZERO read/write on obs_user_system_scope!
        boolean materialized = false;
        if (userRepository != null && userScopePairRepository != null) {
            AuthUser targetUser = userRepository.findByIdForUpdate(userId).orElse(null);
            boolean isSuperAdmin = targetUser != null && targetUser.getRoles() != null && targetUser.getRoles().stream()
                    .anyMatch(r -> r != null && SystemScopeService.ADMIN_ROLE.equals(r.getCode()));

            if (targetUser != null && !isSuperAdmin) {
                Set<String> targetPerms = extractPermissions(targetUser);
                if (targetPerms.isEmpty()) {
                    throw SecurityAdminException.conflict("LEGACY_SCOPE_GRANT_USE_PAIRED_API");
                }
                Instant now = Instant.now();
                String actorName = (grantedBy == null || grantedBy.isBlank()) ? "system" : grantedBy.trim();

                // Pre-cutover genuine historical coexistence protection: if (userId, key) is currently an active
                // genuine historical LEGACY_UNMIGRATED row with no paired-managed legacy row yet, crystallize it into
                // committed SOURCE_LEGACY_COMPAT with a globally unique sourceId BEFORE inserting LEGACY_API_DIRECT.
                if (!migrationCompleted) {
                    boolean hasAnyRoleScope = false;
                    if (roleSystemScopeRepository != null && targetUser.getRoles() != null) {
                        Set<Long> roleIds = targetUser.getRoles().stream()
                                .filter(r -> r != null && r.getId() != null)
                                .map(AuthRole::getId)
                                .collect(Collectors.toSet());
                        hasAnyRoleScope = !roleIds.isEmpty() && !roleSystemScopeRepository.findByRoleIdIn(roleIds).isEmpty();
                    }
                    if (!hasAnyRoleScope) {
                        ObsUserSystemScope existingLegacyRow = scopeRepository
                                .findByUserIdOrderBySystemKeyAsc(userId).stream()
                                .filter(row -> key.equals(row.getSystemKey()))
                                .findFirst()
                                .orElse(null);
                        if (existingLegacyRow != null) {
                            boolean hasPairedManagedLegacy = userScopePairRepository.findByUserId(userId).stream()
                                    .filter(p -> key.equals(p.getSystemKey()))
                                    .anyMatch(PairedAccessService::isPairedManagedLegacyRow);
                            if (!hasPairedManagedLegacy && targetUser.getRoles() != null) {
                                for (AuthRole role : targetUser.getRoles()) {
                                    if (role == null || role.getId() == null || role.getPermissions() == null) {
                                        continue;
                                    }
                                    for (AuthPermission perm : role.getPermissions()) {
                                        if (perm == null || perm.getCode() == null) {
                                            continue;
                                        }
                                        String histSourceId = ObsUserScopePair.boundSourceId(
                                                "hist-legacy:" + existingLegacyRow.getId() + ":r" + role.getId() + ":" + perm.getCode());
                                        ObsUserScopePair histPair = userScopePairRepository
                                                .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
                                                        userId, key, perm.getCode(),
                                                        ObsUserScopePair.SOURCE_LEGACY_COMPAT, histSourceId, role.getId())
                                                .orElse(null);
                                        if (histPair == null) {
                                            histPair = ObsUserScopePair.builder()
                                                    .userId(userId)
                                                    .systemKey(key)
                                                    .permissionCode(perm.getCode())
                                                    .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT)
                                                    .sourceId(histSourceId)
                                                    .sourceRoleId(role.getId())
                                                    .status(ObsUserScopePair.STATUS_ACTIVE)
                                                    .grantedBy(existingLegacyRow.getGrantedBy() != null
                                                            ? existingLegacyRow.getGrantedBy() : actorName)
                                                    .createdAt(existingLegacyRow.getCreatedAt() != null
                                                            ? existingLegacyRow.getCreatedAt() : now)
                                                    .build();
                                            userScopePairRepository.save(histPair);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Instance-versioned LEGACY_API_DIRECT (Round 8 Pillar B):
                // Repeat grant while ACTIVE updates in place (idempotent, same sourceId).
                // Brand-new grant or re-grant after REVOKED creates a fresh unique instance sourceId.
                for (String perm : targetPerms) {
                    List<ObsUserScopePair> existingActive = userScopePairRepository
                            .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndStatus(
                                    userId, key, perm, ObsUserScopePair.SOURCE_LEGACY_API_DIRECT,
                                    ObsUserScopePair.STATUS_ACTIVE);
                    if (!existingActive.isEmpty()) {
                        ObsUserScopePair pair = existingActive.get(0);
                        pair.setGrantedBy(actorName);
                        pair.setRevokedAt(null);
                        pair.setRevokedRevision(null);
                        userScopePairRepository.save(pair);
                    } else {
                        String sourceId = ObsUserScopePair.buildInstanceSourceId("legacy-api", userId, perm, key);
                        ObsUserScopePair pair = ObsUserScopePair.builder()
                                .userId(userId)
                                .systemKey(key)
                                .permissionCode(perm)
                                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_API_DIRECT)
                                .sourceId(sourceId)
                                .sourceRoleId(0L)
                                .status(ObsUserScopePair.STATUS_ACTIVE)
                                .grantedBy(actorName)
                                .approvalRef(null)
                                .createdAt(now)
                                .build();
                        userScopePairRepository.save(pair);
                    }
                }
                userScopePairRepository.flush();
                materialized = true;
            }
        }

        // Pre-cutover only: maintain legacy mirror table obs_user_system_scope.
        if (!migrationCompleted || userScopePairRepository == null) {
            markSeeded(userId);
            if (!scopeRepository.existsByUserIdAndSystemKey(userId, key)) {
                scopeRepository.saveAndFlush(row(userId, key, grantedBy));
            }
        }
        bumpAccessAndUser(userId, grantedBy, materialized);
    }

    @Transactional
    public void revoke(Long userId, String systemKey, String grantedBy) {
        requireUser(userId);
        String key = systemKey == null ? "" : systemKey.trim();
        boolean migrationCompleted = isMigrationCompleted();
        AuthUser targetUser = userRepository == null ? null : userRepository.findByIdForUpdate(userId).orElse(null);
        boolean isSuperAdmin = targetUser != null && targetUser.getRoles() != null && targetUser.getRoles().stream()
                .anyMatch(r -> r != null && SystemScopeService.ADMIN_ROLE.equals(r.getCode()));

        boolean changed = false;
        // Pre-cutover only: touch obs_user_system_scope. Post-cutover: ZERO read/write on obs_user_system_scope!
        if (!migrationCompleted || userScopePairRepository == null) {
            markSeeded(userId);
            List<ObsUserSystemScope> matchingScopeRows = scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                    .filter(row -> row.getSystemKey().equals(key))
                    .toList();
            if (!matchingScopeRows.isEmpty()) {
                matchingScopeRows.forEach(scopeRepository::delete);
                scopeRepository.flush();
                changed = true;
            }
        }

        List<ObsUserScopePair> legacyOwnedToRevoke = List.of();
        if (!isSuperAdmin && userScopePairRepository != null) {
            // Round 6 K & Round 7 Pillar 1: Revoke ONLY STATUS_ACTIVE legacy-owned sources
            // (LEGACY_COMPAT & LEGACY_API_DIRECT). Independent USER_DIRECT grants are NEVER touched.
            legacyOwnedToRevoke = userScopePairRepository
                    .findByUserIdAndSystemKeyAndStatus(userId, key, ObsUserScopePair.STATUS_ACTIVE).stream()
                    .filter(pair -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())
                            || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(pair.getSourceKind()))
                    .toList();
            if (!legacyOwnedToRevoke.isEmpty()) {
                changed = true;
            }
        }

        if (!changed) {
            return;
        }

        long nextRev = bumpAccessAndUser(userId, grantedBy, !isSuperAdmin);
        if (!legacyOwnedToRevoke.isEmpty()) {
            Instant now = Instant.now();
            for (ObsUserScopePair pair : legacyOwnedToRevoke) {
                pair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                pair.setRevokedAt(now);
                pair.setRevokedRevision(nextRev);
                userScopePairRepository.save(pair);
            }
            userScopePairRepository.flush();
        }
    }

    private boolean isMigrationCompleted() {
        return accessMigrationRepository != null
                && accessMigrationRepository.existsByStatus(ObsAccessMigration.STATUS_COMPLETED);
    }

    private static Set<String> extractPermissions(AuthUser user) {
        Set<String> perms = new LinkedHashSet<>();
        if (user != null && user.getRoles() != null) {
            for (AuthRole role : user.getRoles()) {
                if (role != null && role.getPermissions() != null) {
                    for (AuthPermission perm : role.getPermissions()) {
                        if (perm != null && perm.getCode() != null) {
                            perms.add(perm.getCode());
                        }
                    }
                }
            }
        }
        return perms;
    }

    private long bumpAccessAndUser(Long userId, String actor, boolean revoke) {
        long nextRev = accessRevisionService == null ? 0L : accessRevisionService.bumpAccessRevision(actor);
        if (revoke && userRepository != null) {
            userRepository.findById(userId).ifPresent(user -> {
                boolean isSuperAdmin = user.getRoles() != null && user.getRoles().stream()
                        .anyMatch(r -> r != null && SystemScopeService.ADMIN_ROLE.equals(r.getCode()));
                if (!isSuperAdmin) {
                    user.setAuthVersion(user.getAuthVersion() + 1);
                    userRepository.saveAndFlush(user);
                    if (sessionService != null) {
                        sessionService.invalidateUserAfterCommit(userId);
                    }
                }
            });
        }
        return nextRev;
    }

    private void markSeeded(Long userId) {
        if (!hasBeenSeeded(userId)) {
            scopeRepository.saveAndFlush(row(userId, SystemScopeBootstrap.SEEDED_MARKER, "marker"));
        }
    }

    private ObsUserSystemScope row(Long userId, String systemKey, String grantedBy) {
        return ObsUserSystemScope.builder()
                .userId(userId)
                .systemKey(systemKey)
                .grantedBy(grantedBy)
                .createdAt(Instant.now())
                .build();
    }

    private void requireUser(Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId is required");
        }
    }
}
