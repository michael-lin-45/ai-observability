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
        return scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .map(ObsUserSystemScope::getSystemKey)
                .filter(key -> !SystemScopeBootstrap.SEEDED_MARKER.equals(key))
                .toList();
    }

    /** Whether seeding already visited this account; revoking every grant must not undo this fact. */
    public boolean hasBeenSeeded(Long userId) {
        requireUser(userId);
        return scopeRepository.existsByUserIdAndSystemKey(userId, SystemScopeBootstrap.SEEDED_MARKER);
    }

    @Transactional
    public void grant(Long userId, String systemKey, String grantedBy) {
        requireUser(userId);
        String key = systemKey == null ? "" : systemKey.trim();
        if (key.isEmpty() || !systemDirectory.isKnownSystemKey(key)) {
            throw new IllegalArgumentException("systemKey is not a registered system: " + systemKey);
        }

        // Round 7 Pillar 1 (Fix N): Always materialize legacy API grants as LEGACY_API_DIRECT whenever
        // userRepository & userScopePairRepository are wired (preserving @DataJpaTest compatibility when absent).
        // Never branch on hasAnyRoleScope to guess whether to materialize!
        boolean materialized = false;
        if (userRepository != null && userScopePairRepository != null) {
            boolean migrationCompleted = accessMigrationRepository != null
                    && accessMigrationRepository.existsByStatus(ObsAccessMigration.STATUS_COMPLETED);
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

                // Genuine historical coexistence protection: if (userId, key) is currently an active genuine
                // historical LEGACY_UNMIGRATED row with no paired-managed legacy row yet, crystallize it into
                // committed SOURCE_LEGACY_COMPAT BEFORE inserting LEGACY_API_DIRECT so removing LEGACY_API_DIRECT
                // never wipes out the historical role-bound grant nor resurrect it via Step 3 fallback.
                boolean hasAnyRoleScope = false;
                if (roleSystemScopeRepository != null && targetUser.getRoles() != null) {
                    Set<Long> roleIds = targetUser.getRoles().stream()
                            .filter(r -> r != null && r.getId() != null)
                            .map(AuthRole::getId)
                            .collect(Collectors.toSet());
                    hasAnyRoleScope = !roleIds.isEmpty() && !roleSystemScopeRepository.findByRoleIdIn(roleIds).isEmpty();
                }
                if (!migrationCompleted && !hasAnyRoleScope) {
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
                            String histSourceId = "hist-legacy:" + existingLegacyRow.getId();
                            for (AuthRole role : targetUser.getRoles()) {
                                if (role == null || role.getId() == null || role.getPermissions() == null) {
                                    continue;
                                }
                                for (AuthPermission perm : role.getPermissions()) {
                                    if (perm == null || perm.getCode() == null) {
                                        continue;
                                    }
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

                for (String perm : targetPerms) {
                    String sourceId = "legacy-api:" + userId + ":" + perm + ":" + key;
                    ObsUserScopePair pair = userScopePairRepository
                            .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
                                    userId, key, perm, ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, sourceId, 0L)
                            .orElse(null);
                    if (pair == null) {
                        pair = ObsUserScopePair.builder()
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
                    } else {
                        pair.setStatus(ObsUserScopePair.STATUS_ACTIVE);
                        pair.setGrantedBy(actorName);
                        pair.setRevokedAt(null);
                        pair.setRevokedRevision(null);
                    }
                    userScopePairRepository.save(pair);
                }
                userScopePairRepository.flush();
                materialized = true;
            }
        }

        markSeeded(userId);
        if (!scopeRepository.existsByUserIdAndSystemKey(userId, key)) {
            scopeRepository.saveAndFlush(row(userId, key, grantedBy));
        }
        bumpAccessAndUser(userId, grantedBy, materialized);
    }

    @Transactional
    public void revoke(Long userId, String systemKey, String grantedBy) {
        requireUser(userId);
        String key = systemKey == null ? "" : systemKey.trim();
        AuthUser targetUser = userRepository == null ? null : userRepository.findByIdForUpdate(userId).orElse(null);
        boolean isSuperAdmin = targetUser != null && targetUser.getRoles() != null && targetUser.getRoles().stream()
                .anyMatch(r -> r != null && SystemScopeService.ADMIN_ROLE.equals(r.getCode()));
        markSeeded(userId);

        boolean changed = false;
        List<ObsUserSystemScope> matchingScopeRows = scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .filter(row -> row.getSystemKey().equals(key))
                .toList();
        if (!matchingScopeRows.isEmpty()) {
            matchingScopeRows.forEach(scopeRepository::delete);
            scopeRepository.flush();
            changed = true;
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
