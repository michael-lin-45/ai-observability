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

    public static final String LEGACY_COMPAT_APPROVAL_REF = "legacy-compat-api";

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

        // Round 5 I: When migration is COMPLETED or the user already holds role-scoped grants (where Step 3
        // legacy fallback is inactive), map the legacy grant atomically into explicit USER_DIRECT (p, s) pairs
        // so HTTP 200 ALWAYS produces real effective access (or reject cleanly with zero writes if unmappable).
        boolean migrationCompleted = accessMigrationRepository != null
                && accessMigrationRepository.existsByStatus(ObsAccessMigration.STATUS_COMPLETED);
        AuthUser targetUser = userRepository == null ? null : userRepository.findByIdForUpdate(userId).orElse(null);
        boolean isSuperAdmin = targetUser != null && targetUser.getRoles() != null && targetUser.getRoles().stream()
                .anyMatch(r -> r != null && SystemScopeService.ADMIN_ROLE.equals(r.getCode()));
        boolean hasAnyRoleScope = false;
        if (targetUser != null && roleSystemScopeRepository != null && targetUser.getRoles() != null) {
            Set<Long> roleIds = targetUser.getRoles().stream()
                    .filter(r -> r != null && r.getId() != null)
                    .map(AuthRole::getId)
                    .collect(Collectors.toSet());
            hasAnyRoleScope = !roleIds.isEmpty() && !roleSystemScopeRepository.findByRoleIdIn(roleIds).isEmpty();
        }

        boolean needsPairedMaterialization = !isSuperAdmin && (migrationCompleted || hasAnyRoleScope);
        if (needsPairedMaterialization) {
            if (targetUser == null || userScopePairRepository == null) {
                throw SecurityAdminException.conflict("LEGACY_SCOPE_GRANT_USE_PAIRED_API");
            }
            Set<String> targetPerms = extractPermissions(targetUser);
            if (targetPerms.isEmpty()) {
                throw SecurityAdminException.conflict("LEGACY_SCOPE_GRANT_USE_PAIRED_API");
            }
            Instant now = Instant.now();
            String actorName = (grantedBy == null || grantedBy.isBlank()) ? "system" : grantedBy.trim();
            for (String perm : targetPerms) {
                String sourceId = "direct:" + userId + ":" + perm + ":" + key;
                ObsUserScopePair pair = userScopePairRepository
                        .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
                                userId, key, perm, ObsUserScopePair.SOURCE_USER_DIRECT, sourceId, 0L)
                        .orElse(null);
                if (pair == null) {
                    pair = ObsUserScopePair.builder()
                            .userId(userId)
                            .systemKey(key)
                            .permissionCode(perm)
                            .sourceKind(ObsUserScopePair.SOURCE_USER_DIRECT)
                            .sourceId(sourceId)
                            .sourceRoleId(0L)
                            .status(ObsUserScopePair.STATUS_ACTIVE)
                            .grantedBy(actorName)
                            .approvalRef(LEGACY_COMPAT_APPROVAL_REF)
                            .createdAt(now)
                            .build();
                } else {
                    pair.setStatus(ObsUserScopePair.STATUS_ACTIVE);
                    pair.setGrantedBy(actorName);
                    if (pair.getApprovalRef() == null || pair.getApprovalRef().isBlank()) {
                        pair.setApprovalRef(LEGACY_COMPAT_APPROVAL_REF);
                    }
                    pair.setRevokedAt(null);
                    pair.setRevokedRevision(null);
                }
                userScopePairRepository.save(pair);
            }
            userScopePairRepository.flush();
        }

        markSeeded(userId);
        if (!scopeRepository.existsByUserIdAndSystemKey(userId, key)) {
            scopeRepository.saveAndFlush(row(userId, key, grantedBy));
        }
        bumpAccessAndUser(userId, grantedBy, needsPairedMaterialization);
    }

    @Transactional
    public void revoke(Long userId, String systemKey, String grantedBy) {
        requireUser(userId);
        String key = systemKey == null ? "" : systemKey.trim();
        markSeeded(userId);
        scopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .filter(row -> row.getSystemKey().equals(key))
                .forEach(scopeRepository::delete);
        scopeRepository.flush();
        long nextRev = bumpAccessAndUser(userId, grantedBy, true);
        if (userScopePairRepository != null) {
            Instant now = Instant.now();
            List<ObsUserScopePair> activePairs = userScopePairRepository
                    .findByUserIdAndSystemKeyAndStatus(userId, key, ObsUserScopePair.STATUS_ACTIVE);
            for (ObsUserScopePair pair : activePairs) {
                boolean isLegacyCompat = ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind());
                boolean isLegacyMappedDirect = ObsUserScopePair.SOURCE_USER_DIRECT.equals(pair.getSourceKind())
                        && LEGACY_COMPAT_APPROVAL_REF.equals(pair.getApprovalRef());
                if (isLegacyCompat || isLegacyMappedDirect) {
                    pair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                    pair.setRevokedAt(now);
                    pair.setRevokedRevision(nextRev);
                    userScopePairRepository.save(pair);
                }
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
