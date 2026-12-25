package com.observability.security;

import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsRoleSystemScope;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.RoleSystemScopeRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Enforces server-side pair-aware delegation boundaries (Topic 87 §3.1.5, A09, R1).
 * Non-SUPER_ADMIN actors cannot modify protected roles, cannot assign/remove SUPER_ADMIN,
 * cannot delegate permissions, systems, or (permission, system) pairs they do not hold
 * at the current live DB revision, and cannot self-escalate.
 */
@Component
public class AccessDelegationGuard {

    private static final Set<String> PROTECTED_ROLE_CODES = Set.of(
            "SUPER_ADMIN", "OPERATOR", "VIEWER", "AUDITOR");

    private final PairedAccessService pairedAccessService;
    private final RoleSystemScopeRepository roleSystemScopeRepository;
    private final SecurityAuditService auditService;
    private AuthUserRepository userRepository;
    private AccessRevisionService accessRevisionService;
    private TransactionTemplate requiresNewTx;

    public AccessDelegationGuard(PairedAccessService pairedAccessService,
                                 RoleSystemScopeRepository roleSystemScopeRepository,
                                 SecurityAuditService auditService) {
        this.pairedAccessService = pairedAccessService;
        this.roleSystemScopeRepository = roleSystemScopeRepository;
        this.auditService = auditService;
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
    void setTransactionManager(PlatformTransactionManager transactionManager) {
        if (transactionManager != null) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTx = template;
        }
    }

    public boolean isSuperAdmin(CurrentUserPrincipal actor) {
        if (actor == null) {
            return false;
        }
        PairedAccessService.EffectiveAccessResolution live = pairedAccessService.resolve(actor);
        if (live.username() != null) {
            return live.enabled() && live.roleCodes().contains(PairedAccessService.SUPER_ADMIN_ROLE);
        }
        return actor.getRoleCodes().contains(PairedAccessService.SUPER_ADMIN_ROLE);
    }

    /**
     * Unified admin read projection (Round 5 H): returns {@code null} for null/live SUPER_ADMIN
     * (unfiltered), or the exact systems visible under OBS_ROLE_READ / OBS_USER_READ at live DB revision.
     * Write-only permissions NEVER expand admin read visibility.
     */
    public Set<String> visibleAdminReadSystems(CurrentUserPrincipal actor) {
        if (actor == null || isSuperAdmin(actor)) {
            return null;
        }
        PairedAccessService.EffectiveAccessResolution live = pairedAccessService.resolve(actor);
        if (live.username() != null && !live.enabled()) {
            return Set.of();
        }
        Set<String> allowed = new java.util.TreeSet<>();
        allowed.addAll(live.systemsForPermission(PermissionCodes.OBS_ROLE_READ));
        allowed.addAll(live.systemsForPermission(PermissionCodes.OBS_USER_READ));
        return Set.copyOf(allowed);
    }

    public boolean isProtectedRole(AuthRole role) {
        return role != null && (role.isSystemRole() || PROTECTED_ROLE_CODES.contains(role.getCode()));
    }

    public void assertCanModifyRole(CurrentUserPrincipal actor, AuthRole role, HttpServletRequest httpRequest) {
        if (actor == null || isSuperAdmin(actor)) {
            return;
        }
        if (isProtectedRole(role)) {
            auditDenied(actor, "AUTH_ROLE", role == null ? null : String.valueOf(role.getId()),
                    "PROTECTED_ROLE_FORBIDDEN", httpRequest);
            throw SecurityAdminException.forbidden("PROTECTED_ROLE_FORBIDDEN");
        }
    }

    public void assertSuperAdmin(CurrentUserPrincipal actor,
                                 String targetType,
                                 String targetId,
                                 HttpServletRequest httpRequest) {
        if (actor == null || isSuperAdmin(actor)) {
            return;
        }
        auditDenied(actor, targetType, targetId, "SUPER_ADMIN_REQUIRED", httpRequest);
        throw SecurityAdminException.forbidden("SUPER_ADMIN_REQUIRED");
    }

    public void assertCanManageTargetUser(CurrentUserPrincipal actor,
                                          AuthUser targetUser,
                                          HttpServletRequest httpRequest) {
        if (actor == null || targetUser == null || isSuperAdmin(actor)) {
            return;
        }
        boolean targetIsSuperAdmin = targetUser.getRoles() != null && targetUser.getRoles().stream()
                .anyMatch(r -> r != null && PairedAccessService.SUPER_ADMIN_ROLE.equals(r.getCode()));
        if (targetIsSuperAdmin) {
            String targetId = targetUser.getId() == null ? null : String.valueOf(targetUser.getId());
            auditDenied(actor, "AUTH_USER", targetId, "PROTECTED_USER_FORBIDDEN", httpRequest);
            throw SecurityAdminException.forbidden("PROTECTED_USER_FORBIDDEN");
        }
    }

    public void assertCanDeleteRole(CurrentUserPrincipal actor, AuthRole role, HttpServletRequest httpRequest) {
        assertCanModifyRole(actor, role, httpRequest);
        if (actor == null || role == null || isSuperAdmin(actor)) {
            return;
        }
        Set<String> rolePerms = role.getPermissions() == null ? Set.of() : role.getPermissions().stream()
                .filter(p -> p != null && p.getCode() != null)
                .map(AuthPermission::getCode)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> roleSystems = role.getId() == null ? Set.of()
                : roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                .map(ObsRoleSystemScope::getSystemKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        assertCanDelegatePairs(actor, rolePerms, roleSystems,
                "AUTH_ROLE", role.getId() == null ? null : String.valueOf(role.getId()), httpRequest);
    }

    public void assertCanManageRoleMetadata(CurrentUserPrincipal actor, AuthRole role, HttpServletRequest httpRequest) {
        assertCanDeleteRole(actor, role, httpRequest);
    }

    public void assertCanDelegatePermissions(CurrentUserPrincipal actor,
                                             Collection<String> permissionCodes,
                                             String targetType,
                                             String targetId,
                                             HttpServletRequest httpRequest) {
        if (actor == null || permissionCodes == null || permissionCodes.isEmpty()) {
            return;
        }
        PairedAccessService.EffectiveAccessResolution live = resolveLiveActorForDelegation(
                actor, targetType, targetId, httpRequest);
        if (live == null) {
            return;
        }
        Set<String> held = heldPermissions(actor, live);
        for (String code : permissionCodes) {
            if (!held.contains(code)) {
                auditDenied(actor, targetType, targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
            }
        }
    }

    public void assertCanDelegateSystems(CurrentUserPrincipal actor,
                                         Collection<String> systemKeys,
                                         String targetType,
                                         String targetId,
                                         HttpServletRequest httpRequest) {
        if (actor == null || systemKeys == null || systemKeys.isEmpty()) {
            return;
        }
        PairedAccessService.EffectiveAccessResolution live = resolveLiveActorForDelegation(
                actor, targetType, targetId, httpRequest);
        if (live == null) {
            return;
        }
        Set<String> delegable = live.visibleSystemsUnion();
        for (String key : systemKeys) {
            if (!delegable.contains(key)) {
                auditDenied(actor, targetType, targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
            }
        }
    }

    /**
     * Pair-aware delegation guard: verifies actor holds every permission, every system,
     * and every ordered (permissionCode, systemKey) pair in the Cartesian product.
     */
    public void assertCanDelegatePairs(CurrentUserPrincipal actor,
                                       Collection<String> permissionCodes,
                                       Collection<String> systemKeys,
                                       String targetType,
                                       String targetId,
                                       HttpServletRequest httpRequest) {
        if (actor == null) {
            return;
        }
        boolean hasPerms = permissionCodes != null && !permissionCodes.isEmpty();
        boolean hasSystems = systemKeys != null && !systemKeys.isEmpty();
        if (!hasPerms && !hasSystems) {
            return;
        }
        PairedAccessService.EffectiveAccessResolution live = resolveLiveActorForDelegation(
                actor, targetType, targetId, httpRequest);
        if (live == null) {
            return;
        }
        Set<String> held = heldPermissions(actor, live);
        if (hasPerms) {
            for (String perm : permissionCodes) {
                if (!held.contains(perm)) {
                    auditDenied(actor, targetType, targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                    throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
                }
            }
        }
        if (hasSystems) {
            Set<String> delegableSystems = live.visibleSystemsUnion();
            for (String sys : systemKeys) {
                if (!delegableSystems.contains(sys)) {
                    auditDenied(actor, targetType, targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                    throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
                }
            }
        }
        if (hasPerms && hasSystems) {
            for (String perm : permissionCodes) {
                Set<String> allowedSystems = live.systemsForPermission(perm);
                for (String sys : systemKeys) {
                    if (!allowedSystems.contains(sys)) {
                        auditDenied(actor, targetType, targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                        throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
                    }
                }
            }
        }
    }

    /**
     * Pair-aware delegation guard for an explicit set of newly added (permissionCode, systemKey) pairs.
     */
    public void assertCanDelegatePairSet(CurrentUserPrincipal actor,
                                         Collection<PairedAccessService.AccessPair> pairs,
                                         String targetType,
                                         String targetId,
                                         HttpServletRequest httpRequest) {
        if (actor == null || pairs == null || pairs.isEmpty()) {
            return;
        }
        PairedAccessService.EffectiveAccessResolution live = resolveLiveActorForDelegation(
                actor, targetType, targetId, httpRequest);
        if (live == null) {
            return;
        }
        Set<String> held = heldPermissions(actor, live);
        for (PairedAccessService.AccessPair pair : pairs) {
            if (pair == null) {
                continue;
            }
            if (!held.contains(pair.permissionCode())
                    || !live.systemsForPermission(pair.permissionCode()).contains(pair.systemKey())) {
                auditDenied(actor, targetType, targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
            }
        }
    }

    public void assertCanDelegateUserPair(CurrentUserPrincipal actor,
                                          Long targetUserId,
                                          String permissionCode,
                                          String systemKey,
                                          HttpServletRequest httpRequest) {
        if (actor == null) {
            return;
        }
        if (userRepository != null && targetUserId != null) {
            userRepository.findById(targetUserId)
                    .ifPresent(target -> assertCanManageTargetUser(actor, target, httpRequest));
        }
        String targetId = targetUserId == null ? null : String.valueOf(targetUserId);
        // Enforced identically for both self and other target users (R1): actor must hold the exact (p, s) pair.
        assertCanDelegatePairs(actor, Set.of(permissionCode), Set.of(systemKey), "AUTH_USER", targetId, httpRequest);
    }

    public void assertCanRevokeUserPair(CurrentUserPrincipal actor,
                                        Long targetUserId,
                                        String permissionCode,
                                        String systemKey,
                                        HttpServletRequest httpRequest) {
        assertCanDelegateUserPair(actor, targetUserId, permissionCode, systemKey, httpRequest);
    }

    /**
     * Non-throwing, audit-free capability check for whether {@code actor} may revoke a user-owned
     * {@code (permissionCode, systemKey)} pair on {@code targetUser} at the live DB revision.
     */
    public boolean canActorRevokeUserPair(CurrentUserPrincipal actor,
                                          AuthUser targetUser,
                                          String permissionCode,
                                          String systemKey) {
        if (actor == null || permissionCode == null || permissionCode.isBlank()
                || systemKey == null || systemKey.isBlank()) {
            return false;
        }
        PairedAccessService.EffectiveAccessResolution live = pairedAccessService.resolve(actor);
        if (live.username() != null) {
            if (!live.enabled()) {
                return false;
            }
            if (live.roleCodes().contains(PairedAccessService.SUPER_ADMIN_ROLE)) {
                return true;
            }
        } else if (actor.getRoleCodes().contains(PairedAccessService.SUPER_ADMIN_ROLE)) {
            return true;
        }
        if (targetUser != null && targetUser.getRoles() != null && targetUser.getRoles().stream()
                .anyMatch(r -> r != null && PairedAccessService.SUPER_ADMIN_ROLE.equals(r.getCode()))) {
            return false;
        }
        Set<String> held = heldPermissions(actor, live);
        if (!held.contains(PermissionCodes.OBS_ROLE_WRITE)) {
            return false;
        }
        if (!held.contains(permissionCode)) {
            return false;
        }
        return live.systemsForPermission(permissionCode).contains(systemKey);
    }

    public void assertCanDelegateLegacySystemGrant(CurrentUserPrincipal actor,
                                                   Long targetUserId,
                                                   String systemKey,
                                                   HttpServletRequest httpRequest) {
        if (actor == null || systemKey == null || systemKey.isBlank()) {
            return;
        }
        String targetId = targetUserId == null ? null : String.valueOf(targetUserId);
        Set<String> targetPerms = Set.of();
        if (userRepository != null && targetUserId != null) {
            AuthUser target = userRepository.findById(targetUserId).orElse(null);
            if (target != null) {
                assertCanManageTargetUser(actor, target, httpRequest);
                targetPerms = extractUserPermissions(target);
            }
        }
        if (targetPerms.isEmpty()) {
            assertCanDelegateSystems(actor, Set.of(systemKey), "USER_SYSTEM_SCOPE", targetId, httpRequest);
        } else {
            assertCanDelegatePairs(actor, targetPerms, Set.of(systemKey), "USER_SYSTEM_SCOPE", targetId, httpRequest);
        }
    }

    public void assertCanAssignRoles(CurrentUserPrincipal actor,
                                     AuthUser targetUser,
                                     Collection<AuthRole> nextRoles,
                                     HttpServletRequest httpRequest) {
        if (actor == null) {
            return;
        }
        String targetId = targetUser == null || targetUser.getId() == null ? null : String.valueOf(targetUser.getId());
        PairedAccessService.EffectiveAccessResolution live = resolveLiveActorForDelegation(
                actor, "AUTH_USER", targetId, httpRequest);
        if (live == null) {
            return;
        }
        assertCanManageTargetUser(actor, targetUser, httpRequest);

        Set<String> currentCodes = targetUser == null || targetUser.getRoles() == null
                ? Set.of()
                : targetUser.getRoles().stream().map(AuthRole::getCode).collect(Collectors.toSet());
        Set<String> nextCodes = nextRoles == null
                ? Set.of()
                : nextRoles.stream().map(AuthRole::getCode).collect(Collectors.toSet());

        // Non-SUPER_ADMIN cannot assign or remove SUPER_ADMIN.
        if (currentCodes.contains(PairedAccessService.SUPER_ADMIN_ROLE)
                != nextCodes.contains(PairedAccessService.SUPER_ADMIN_ROLE)) {
            auditDenied(actor, "AUTH_USER", targetId, "PROTECTED_ROLE_FORBIDDEN", httpRequest);
            throw SecurityAdminException.forbidden("PROTECTED_ROLE_FORBIDDEN");
        }

        // Non-SUPER_ADMIN cannot assign newly added roles OR remove existing roles whose permissions,
        // systems, or (p, s) pairs exceed their own live scope (Round 4 C).
        Set<String> addedRoleCodes = new LinkedHashSet<>(nextCodes);
        addedRoleCodes.removeAll(currentCodes);
        Set<String> removedRoleCodes = new LinkedHashSet<>(currentCodes);
        removedRoleCodes.removeAll(nextCodes);
        Set<String> addedPermsAcrossRoles = new LinkedHashSet<>();
        boolean nextRolesHaveAnySystemScope = false;
        if (nextRoles != null) {
            for (AuthRole role : nextRoles) {
                if (role == null) {
                    continue;
                }
                Set<String> roleSystems = role.getId() == null
                        ? Set.of()
                        : roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                        .map(ObsRoleSystemScope::getSystemKey)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                if (!roleSystems.isEmpty()) {
                    nextRolesHaveAnySystemScope = true;
                }
                if (!addedRoleCodes.contains(role.getCode())) {
                    continue;
                }
                Set<String> rolePerms = role.getPermissions() == null
                        ? Set.of()
                        : role.getPermissions().stream()
                        .filter(p -> p != null && p.getCode() != null)
                        .map(AuthPermission::getCode)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                addedPermsAcrossRoles.addAll(rolePerms);
                assertCanDelegatePairs(actor, rolePerms, roleSystems, "AUTH_USER", targetId, httpRequest);
            }
        }
        if (targetUser != null && targetUser.getRoles() != null && !removedRoleCodes.isEmpty()) {
            for (AuthRole role : targetUser.getRoles()) {
                if (role == null || !removedRoleCodes.contains(role.getCode())) {
                    continue;
                }
                Set<String> roleSystems = role.getId() == null
                        ? Set.of()
                        : roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                        .map(ObsRoleSystemScope::getSystemKey)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                Set<String> rolePerms = role.getPermissions() == null
                        ? Set.of()
                        : role.getPermissions().stream()
                        .filter(p -> p != null && p.getCode() != null)
                        .map(AuthPermission::getCode)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                assertCanDelegatePairs(actor, rolePerms, roleSystems, "AUTH_USER", targetId, httpRequest);
            }
        }

        // Guard pre-migration fallback for newly added permissions on unscoped roles.
        if (targetUser != null && !addedPermsAcrossRoles.isEmpty() && !nextRolesHaveAnySystemScope) {
            Set<String> unmigratedLegacySystems = pairedAccessService.unmigratedLegacySystems(targetUser);
            if (!unmigratedLegacySystems.isEmpty()) {
                assertCanDelegatePairs(actor, addedPermsAcrossRoles, unmigratedLegacySystems,
                        "AUTH_USER", targetId, httpRequest);
            }
        }

        // Exact effective-pair simulation: checks BOTH effective additions AND effective removals
        // against actor's live (p, s) boundary (Round 4 C).
        PairedAccessService.MemberPairDiff effectiveDiff =
                pairedAccessService.simulateUserRolesMutationDiff(targetUser, nextRoles);
        if (!effectiveDiff.addedPairs().isEmpty()) {
            assertCanDelegatePairSet(actor, effectiveDiff.addedPairs(), "AUTH_USER", targetId, httpRequest);
        }
        if (!effectiveDiff.removedPairs().isEmpty()) {
            assertCanDelegatePairSet(actor, effectiveDiff.removedPairs(), "AUTH_USER", targetId, httpRequest);
        }
    }

    public boolean actorHoldsLivePermission(CurrentUserPrincipal actor, String permissionCode) {
        if (actor == null || permissionCode == null || permissionCode.isBlank()) {
            return false;
        }
        if (isSuperAdmin(actor)) {
            return true;
        }
        PairedAccessService.EffectiveAccessResolution live = pairedAccessService.resolve(actor);
        if (live.username() != null && !live.enabled()) {
            return false;
        }
        return heldPermissions(actor, live).contains(permissionCode.trim());
    }

    private PairedAccessService.EffectiveAccessResolution resolveLiveActorForDelegation(
            CurrentUserPrincipal actor,
            String targetType,
            String targetId,
            HttpServletRequest httpRequest) {
        if (accessRevisionService != null) {
            accessRevisionService.currentAccessRevision();
        }
        PairedAccessService.EffectiveAccessResolution live = pairedAccessService.resolve(actor);
        if (live.username() != null) {
            if (!live.enabled()) {
                auditDenied(actor, targetType, targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
            }
            if (live.roleCodes().contains(PairedAccessService.SUPER_ADMIN_ROLE)) {
                return null;
            }
            return live;
        }
        if (actor.getRoleCodes().contains(PairedAccessService.SUPER_ADMIN_ROLE)) {
            return null;
        }
        return live;
    }

    private Set<String> heldPermissions(CurrentUserPrincipal actor,
                                        PairedAccessService.EffectiveAccessResolution live) {
        if (live.username() != null && userRepository != null && actor.getUserId() != null) {
            return userRepository.findById(actor.getUserId())
                    .map(AccessDelegationGuard::extractUserPermissions)
                    .orElse(Set.of());
        }
        return actor.getPermissionCodes();
    }

    private static Set<String> extractUserPermissions(AuthUser user) {
        if (user == null || !user.isEnabled() || user.getRoles() == null) {
            return Set.of();
        }
        Set<String> perms = new LinkedHashSet<>();
        for (AuthRole role : user.getRoles()) {
            if (role != null && role.getPermissions() != null) {
                for (AuthPermission perm : role.getPermissions()) {
                    if (perm != null && perm.getCode() != null) {
                        perms.add(perm.getCode());
                    }
                }
            }
        }
        return perms;
    }

    private void auditDenied(CurrentUserPrincipal actor, String targetType, String targetId,
                             String reason, HttpServletRequest httpRequest) {
        if (auditService == null) {
            return;
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        Runnable write = () -> auditService.record(actor, "ACCESS_DELEGATION_DENIED",
                targetType, targetId, "DENIED", details, httpRequest);
        if (requiresNewTx != null) {
            requiresNewTx.executeWithoutResult(status -> write.run());
        } else {
            write.run();
        }
    }
}
