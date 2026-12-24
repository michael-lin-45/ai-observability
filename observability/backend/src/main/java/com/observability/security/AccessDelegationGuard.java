package com.observability.security;

import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsRoleSystemScope;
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
 * Enforces server-side delegation boundaries (Topic 87 §3.1.5, A09).
 * Non-SUPER_ADMIN actors cannot modify protected roles, cannot assign/remove SUPER_ADMIN,
 * cannot delegate permissions or systems they do not hold, and cannot self-escalate.
 */
@Component
public class AccessDelegationGuard {

    private static final Set<String> PROTECTED_ROLE_CODES = Set.of(
            "SUPER_ADMIN", "OPERATOR", "VIEWER", "AUDITOR");

    private final PairedAccessService pairedAccessService;
    private final RoleSystemScopeRepository roleSystemScopeRepository;
    private final SecurityAuditService auditService;
    private TransactionTemplate requiresNewTx;

    public AccessDelegationGuard(PairedAccessService pairedAccessService,
                                 RoleSystemScopeRepository roleSystemScopeRepository,
                                 SecurityAuditService auditService) {
        this.pairedAccessService = pairedAccessService;
        this.roleSystemScopeRepository = roleSystemScopeRepository;
        this.auditService = auditService;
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
        return actor != null && actor.getRoleCodes().contains(PairedAccessService.SUPER_ADMIN_ROLE);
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

    public void assertCanDelegatePermissions(CurrentUserPrincipal actor,
                                             Collection<String> permissionCodes,
                                             String targetType,
                                             String targetId,
                                             HttpServletRequest httpRequest) {
        if (actor == null || isSuperAdmin(actor) || permissionCodes == null || permissionCodes.isEmpty()) {
            return;
        }
        Set<String> held = actor.getPermissionCodes();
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
        if (actor == null || isSuperAdmin(actor) || systemKeys == null || systemKeys.isEmpty()) {
            return;
        }
        Set<String> delegable = pairedAccessService.visibleSystemsUnion(actor);
        for (String key : systemKeys) {
            if (!delegable.contains(key)) {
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
        if (actor == null || isSuperAdmin(actor)) {
            return;
        }
        String targetId = targetUserId == null ? null : String.valueOf(targetUserId);
        if (actor.getUserId() != null && actor.getUserId().equals(targetUserId)) {
            // Self-escalation check: actor cannot grant themselves a (p, s) pair they do not already hold.
            Set<String> ownForPerm = pairedAccessService.effectiveSystemsForPermission(actor, permissionCode);
            if (!actor.getPermissionCodes().contains(permissionCode) || !ownForPerm.contains(systemKey)) {
                auditDenied(actor, "AUTH_USER", targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
            }
        }
        assertCanDelegatePermissions(actor, Set.of(permissionCode), "AUTH_USER", targetId, httpRequest);
        assertCanDelegateSystems(actor, Set.of(systemKey), "AUTH_USER", targetId, httpRequest);
    }

    public void assertCanAssignRoles(CurrentUserPrincipal actor,
                                     AuthUser targetUser,
                                     Collection<AuthRole> nextRoles,
                                     HttpServletRequest httpRequest) {
        if (actor == null || isSuperAdmin(actor)) {
            return;
        }
        String targetId = targetUser == null || targetUser.getId() == null ? null : String.valueOf(targetUser.getId());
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

        // Non-SUPER_ADMIN cannot assign newly added roles whose permissions or systems exceed their own scope.
        Set<String> addedRoleCodes = new LinkedHashSet<>(nextCodes);
        addedRoleCodes.removeAll(currentCodes);
        if (addedRoleCodes.isEmpty()) {
            return;
        }
        Set<String> actorPermissions = actor.getPermissionCodes();
        Set<String> actorSystems = pairedAccessService.visibleSystemsUnion(actor);
        for (AuthRole role : nextRoles) {
            if (!addedRoleCodes.contains(role.getCode())) {
                continue;
            }
            if (role.getPermissions() != null) {
                for (AuthPermission perm : role.getPermissions()) {
                    if (perm != null && !actorPermissions.contains(perm.getCode())) {
                        auditDenied(actor, "AUTH_USER", targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                        throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
                    }
                }
            }
            if (role.getId() != null) {
                for (ObsRoleSystemScope scope : roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId())) {
                    if (!actorSystems.contains(scope.getSystemKey())) {
                        auditDenied(actor, "AUTH_USER", targetId, "DELEGATION_SCOPE_EXCEEDED", httpRequest);
                        throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
                    }
                }
            }
        }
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
