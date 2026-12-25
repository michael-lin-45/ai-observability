package com.observability.security;

import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessMigration;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.ObsUserScopePair;
import com.observability.repository.AccessMigrationRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.security.dto.AccessSourceDto;
import com.observability.security.dto.UserEffectiveAccessResponse;
import com.observability.security.dto.UserLegacyMigrateToRoleRequest;
import com.observability.security.dto.UserScopePairRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * User-level effective access inspection, direct (p, s) pair management, and atomic legacy-to-role migration.
 */
@Service
public class UserAccessService {

    private final AuthUserRepository userRepository;
    private final AuthRoleRepository roleRepository;
    private final RoleSystemScopeRepository roleSystemScopeRepository;
    private final UserScopePairRepository userScopePairRepository;
    private final UserSystemScopeRepository userSystemScopeRepository;
    private final PairedAccessService pairedAccessService;
    private final AccessRevisionService accessRevisionService;
    private final AccessDelegationGuard delegationGuard;
    private final SecurityAuditService auditService;
    private final SecuritySessionService sessionService;
    private AccessMigrationRepository accessMigrationRepository;
    private TransactionTemplate requiresNewTx;

    @Autowired(required = false)
    void setAccessMigrationRepository(AccessMigrationRepository accessMigrationRepository) {
        this.accessMigrationRepository = accessMigrationRepository;
    }

    @Autowired(required = false)
    void setTransactionManager(PlatformTransactionManager transactionManager) {
        if (transactionManager != null) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTx = template;
        }
    }

    public UserAccessService(AuthUserRepository userRepository,
                             AuthRoleRepository roleRepository,
                             RoleSystemScopeRepository roleSystemScopeRepository,
                             UserScopePairRepository userScopePairRepository,
                             UserSystemScopeRepository userSystemScopeRepository,
                             PairedAccessService pairedAccessService,
                             AccessRevisionService accessRevisionService,
                             AccessDelegationGuard delegationGuard,
                             SecurityAuditService auditService,
                             SecuritySessionService sessionService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.roleSystemScopeRepository = roleSystemScopeRepository;
        this.userScopePairRepository = userScopePairRepository;
        this.userSystemScopeRepository = userSystemScopeRepository;
        this.pairedAccessService = pairedAccessService;
        this.accessRevisionService = accessRevisionService;
        this.delegationGuard = delegationGuard;
        this.auditService = auditService;
        this.sessionService = sessionService;
    }

    @Transactional(readOnly = true)
    public UserEffectiveAccessResponse getEffectiveAccess(CurrentUserPrincipal actor, Long userId) {
        if (userId == null) {
            throw SecurityAdminException.badRequest("USER_ID_REQUIRED");
        }
        AuthUser user = userRepository.findById(userId)
                .orElseThrow(() -> SecurityAdminException.notFound("USER_NOT_FOUND"));
        return buildEffectiveResponse(actor, user);
    }

    @Transactional
    public UserEffectiveAccessResponse grantUserScopePair(CurrentUserPrincipal actor,
                                                          Long userId,
                                                          UserScopePairRequest request,
                                                          HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("SCOPE_PAIR_REQUEST_REQUIRED");
        }
        AuthUser user = lockUser(userId);
        String permissionCode = normalizePermission(request.permissionCode());
        String systemKey = normalizeActiveSystem(request.systemKey());

        // Direct pair grants cannot create functional capabilities outside the user's roles (87 §3.1.2).
        Set<String> userPerms = userPermissions(user);
        if (!userPerms.contains(permissionCode)) {
            throw SecurityAdminException.badRequest("USER_LACKS_PERMISSION");
        }
        delegationGuard.assertCanDelegateUserPair(actor, userId, permissionCode, systemKey, httpRequest);

        // Instance-versioned USER_DIRECT (Round 8 Pillar B):
        // Active repeat grant updates in place (idempotent, same sourceId).
        // Brand-new grant or re-grant after revoke inserts a new unique instance sourceId,
        // keeping prior REVOKED rows immutable so stale revokes never hit the new grant.
        Instant now = Instant.now();
        String actorName = actor == null ? "system" : actor.getUsername();
        List<ObsUserScopePair> existingActive = userScopePairRepository
                .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndStatus(
                        userId, systemKey, permissionCode, ObsUserScopePair.SOURCE_USER_DIRECT,
                        ObsUserScopePair.STATUS_ACTIVE);
        ObsUserScopePair pair;
        if (!existingActive.isEmpty()) {
            pair = existingActive.get(0);
            pair.setGrantedBy(actorName);
            pair.setApprovalRef(trimToNull(request.approvalRef(), 128));
            pair.setRevokedAt(null);
            pair.setRevokedRevision(null);
        } else {
            String sourceId = ObsUserScopePair.buildInstanceSourceId("direct", userId, permissionCode, systemKey);
            pair = ObsUserScopePair.builder()
                    .userId(userId)
                    .systemKey(systemKey)
                    .permissionCode(permissionCode)
                    .sourceKind(ObsUserScopePair.SOURCE_USER_DIRECT)
                    .sourceId(sourceId)
                    .sourceRoleId(0L)
                    .status(ObsUserScopePair.STATUS_ACTIVE)
                    .grantedBy(actorName)
                    .approvalRef(trimToNull(request.approvalRef(), 128))
                    .createdAt(now)
                    .build();
        }
        userScopePairRepository.saveAndFlush(pair);

        long nextRevision = accessRevisionService.bumpAccessRevision(actorName);
        user.setAuthVersion(user.getAuthVersion() + 1);
        userRepository.saveAndFlush(user);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("targetUserId", userId);
        details.put("permissionCode", permissionCode);
        details.put("systemKey", systemKey);
        details.put("sourceKind", ObsUserScopePair.SOURCE_USER_DIRECT);
        details.put("sourceId", pair.getSourceId());
        details.put("accessRevision", nextRevision);
        if (pair.getApprovalRef() != null) {
            details.put("approvalRef", pair.getApprovalRef());
        }
        auditService.record(actor, "USER_SCOPE_PAIR_GRANTED", "AUTH_USER",
                String.valueOf(userId), "SUCCESS", details, httpRequest);
        sessionService.invalidateUserAfterCommit(userId);
        return buildEffectiveResponse(actor, user);
    }

    @Transactional
    public UserEffectiveAccessResponse revokeUserScopePair(CurrentUserPrincipal actor,
                                                           Long userId,
                                                           String rawPermissionCode,
                                                           String rawSystemKey,
                                                           String rawSourceKind,
                                                           HttpServletRequest httpRequest) {
        return revokeUserScopePair(actor, userId, rawPermissionCode, rawSystemKey, rawSourceKind, null, httpRequest);
    }

    @Transactional
    public UserEffectiveAccessResponse revokeUserScopePair(CurrentUserPrincipal actor,
                                                           Long userId,
                                                           String rawPermissionCode,
                                                           String rawSystemKey,
                                                           String rawSourceKind,
                                                           String rawSourceId,
                                                           HttpServletRequest httpRequest) {
        // 1. Validate required userId, permissionCode & systemKey (HTTP 400).
        if (userId == null) {
            throw SecurityAdminException.badRequest("USER_ID_REQUIRED");
        }
        String permissionCode = normalizePermission(rawPermissionCode);
        String systemKey = rawSystemKey == null ? "" : rawSystemKey.trim();
        if (systemKey.isEmpty()) {
            throw SecurityAdminException.badRequest("SYSTEM_KEY_INVALID");
        }

        // Acquire pessimistic lock BEFORE delegationGuard reads AuthUser so concurrent revokes serialize
        // cleanly on the row lock instead of triggering Hibernate L1 StaleObjectStateException (Round 8).
        // Defer 404 USER_NOT_FOUND until after 403/400 checks so unauthorized actors cannot probe existence.
        AuthUser user = userRepository.findByIdForUpdate(userId).orElse(null);

        // 2. Authorization check FIRST (HTTP 403 BEFORE 400-sourceKind / 404 / 409!).
        delegationGuard.assertCanRevokeUserPair(actor, userId, permissionCode, systemKey, httpRequest);

        // 3. Normalize optional sourceKind & sourceId (blank treated as unspecified).
        String sourceKind = trimToNull(rawSourceKind, 32);
        if (sourceKind != null) {
            sourceKind = sourceKind.toUpperCase(Locale.ROOT);
            if (!ObsUserScopePair.SOURCE_USER_DIRECT.equals(sourceKind)
                    && !ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(sourceKind)
                    && !ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(sourceKind)) {
                throw SecurityAdminException.badRequest("SOURCE_KIND_INVALID");
            }
        }
        String sourceId = trimToNull(rawSourceId, 128);
        if (user == null) {
            throw SecurityAdminException.notFound("USER_NOT_FOUND");
        }

        // 4. Load FULL active revocable set for (userId, permissionCode, systemKey) (NEVER ROLE!).
        List<ObsUserScopePair> allRevocable = userScopePairRepository
                .findByUserIdAndStatus(userId, ObsUserScopePair.STATUS_ACTIVE).stream()
                .filter(pair -> ObsUserScopePair.SOURCE_USER_DIRECT.equals(pair.getSourceKind())
                        || ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())
                        || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(pair.getSourceKind()))
                .filter(pair -> permissionCode.equals(pair.getPermissionCode())
                        && systemKey.equals(pair.getSystemKey()))
                .toList();

        // 5. Not found -> 404 with zero mutation or revision bump.
        if (allRevocable.isEmpty()) {
            throw SecurityAdminException.notFound("SCOPE_PAIR_NOT_FOUND");
        }

        // 6. Strict O/S contract: evaluate sourceKind requirement on FULL allRevocable BEFORE sourceId!
        ObsUserScopePair targetPair;
        if (sourceKind == null) {
            if (allRevocable.size() > 1) {
                throwAmbiguousRevoke(actor, userId, permissionCode, systemKey, null,
                        allRevocable.size(), httpRequest);
            }
            ObsUserScopePair only = allRevocable.get(0);
            if (sourceId != null && !sourceId.equals(only.getSourceId())) {
                throw SecurityAdminException.notFound("SCOPE_PAIR_NOT_FOUND");
            }
            targetPair = only;
        } else {
            final String targetSourceKind = sourceKind;
            List<ObsUserScopePair> byKind = allRevocable.stream()
                    .filter(pair -> targetSourceKind.equals(pair.getSourceKind()))
                    .toList();
            if (byKind.isEmpty()) {
                throw SecurityAdminException.notFound("SCOPE_PAIR_NOT_FOUND");
            }
            if (byKind.size() > 1) {
                if (sourceId == null) {
                    throwAmbiguousRevoke(actor, userId, permissionCode, systemKey, sourceKind,
                            byKind.size(), httpRequest);
                }
                List<ObsUserScopePair> byId = byKind.stream()
                        .filter(pair -> sourceId.equals(pair.getSourceId()))
                        .toList();
                if (byId.isEmpty()) {
                    throw SecurityAdminException.notFound("SCOPE_PAIR_NOT_FOUND");
                }
                if (byId.size() > 1) {
                    throwAmbiguousRevoke(actor, userId, permissionCode, systemKey, sourceKind,
                            byId.size(), httpRequest);
                }
                targetPair = byId.get(0);
            } else {
                ObsUserScopePair only = byKind.get(0);
                if (sourceId != null && !sourceId.equals(only.getSourceId())) {
                    throw SecurityAdminException.notFound("SCOPE_PAIR_NOT_FOUND");
                }
                targetPair = only;
            }
        }

        // 7. Single exact match -> revoke that exact row.
        Instant now = Instant.now();
        String actorName = actor == null ? "system" : actor.getUsername();
        long nextRevision = accessRevisionService.bumpAccessRevision(actorName);

        targetPair.setStatus(ObsUserScopePair.STATUS_REVOKED);
        targetPair.setRevokedAt(now);
        targetPair.setRevokedRevision(nextRevision);
        userScopePairRepository.saveAndFlush(targetPair);

        String effectiveSourceKind = targetPair.getSourceKind();
        String effectiveSourceId = targetPair.getSourceId();
        boolean revokedLegacyOwned = ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(effectiveSourceKind)
                || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(effectiveSourceKind);

        // Pre-cutover only: delete obs_user_system_scope mirror when zero active legacy-owned pairs remain.
        if (revokedLegacyOwned && !isMigrationCompleted()) {
            boolean anyRemainingLegacyOwned = userScopePairRepository
                    .findByUserIdAndSystemKeyAndStatus(userId, systemKey, ObsUserScopePair.STATUS_ACTIVE)
                    .stream()
                    .anyMatch(p -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(p.getSourceKind())
                            || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(p.getSourceKind()));
            if (!anyRemainingLegacyOwned) {
                userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                        .filter(row -> systemKey.equals(row.getSystemKey()))
                        .forEach(userSystemScopeRepository::delete);
                userSystemScopeRepository.flush();
            }
        }

        user.setAuthVersion(user.getAuthVersion() + 1);
        userRepository.saveAndFlush(user);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("targetUserId", userId);
        details.put("permissionCode", permissionCode);
        details.put("systemKey", systemKey);
        details.put("sourceKind", effectiveSourceKind);
        if (effectiveSourceId != null) {
            details.put("sourceId", effectiveSourceId);
        }
        details.put("accessRevision", nextRevision);
        auditService.record(actor, "USER_SCOPE_PAIR_REVOKED", "AUTH_USER",
                String.valueOf(userId), "SUCCESS", details, httpRequest);
        sessionService.invalidateUserAfterCommit(userId);
        return buildEffectiveResponse(actor, user);
    }

    private void throwAmbiguousRevoke(CurrentUserPrincipal actor, Long userId, String permissionCode,
                                      String systemKey, String sourceKind, int candidateCount,
                                      HttpServletRequest httpRequest) {
        Map<String, Object> deniedDetails = new LinkedHashMap<>();
        deniedDetails.put("targetUserId", userId);
        deniedDetails.put("permissionCode", permissionCode);
        deniedDetails.put("systemKey", systemKey);
        if (sourceKind != null) {
            deniedDetails.put("sourceKind", sourceKind);
        }
        deniedDetails.put("reason", "SCOPE_SOURCE_AMBIGUOUS");
        recordAuditInNewTx(actor, "USER_SCOPE_PAIR_REVOKE_DENIED", "AUTH_USER",
                String.valueOf(userId), "DENIED", deniedDetails, httpRequest);
        throw SecurityAdminException.conflict("SCOPE_SOURCE_AMBIGUOUS",
                Map.of("reason", "SCOPE_SOURCE_AMBIGUOUS", "candidateCount", candidateCount));
    }

    private void recordAuditInNewTx(CurrentUserPrincipal actor, String action, String targetType,
                                    String targetId, String outcome, Map<String, Object> details,
                                    HttpServletRequest httpRequest) {
        if (auditService == null) {
            return;
        }
        Runnable write = () -> auditService.record(actor, action, targetType, targetId, outcome, details, httpRequest);
        if (requiresNewTx != null) {
            requiresNewTx.executeWithoutResult(status -> write.run());
        } else {
            write.run();
        }
    }

    @Transactional
    public UserEffectiveAccessResponse migrateLegacyToRole(CurrentUserPrincipal actor,
                                                           Long userId,
                                                           UserLegacyMigrateToRoleRequest request,
                                                           HttpServletRequest httpRequest) {
        if (request == null || request.roleCode() == null || request.roleCode().isBlank()) {
            throw SecurityAdminException.badRequest("ROLE_CODE_REQUIRED");
        }
        AuthUser user = lockUser(userId);
        if (request.expectedUserVersion() != null && user.getVersion() != request.expectedUserVersion()) {
            throw SecurityAdminException.conflict("SECURITY_VERSION_CONFLICT",
                    Map.of("expectedVersion", user.getVersion(), "providedVersion", request.expectedUserVersion()));
        }
        String roleCode = request.roleCode().trim().toUpperCase(Locale.ROOT);
        AuthRole targetRole = roleRepository.findByCode(roleCode)
                .orElseThrow(() -> SecurityAdminException.badRequest("UNKNOWN_ROLE_CODE"));

        Set<String> roleSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(targetRole.getId()).stream()
                .map(ObsRoleSystemScope::getSystemKey)
                .collect(Collectors.toCollection(TreeSet::new));
        if (roleSystems.isEmpty()) {
            throw SecurityAdminException.conflict("ROLE_SYSTEM_SCOPE_EMPTY");
        }

        Set<String> rolePerms = targetRole.getPermissions() == null ? Set.of() : targetRole.getPermissions().stream()
                .filter(p -> p != null && p.getCode() != null)
                .map(AuthPermission::getCode)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> filterSystems = request.systemKeys() == null || request.systemKeys().isEmpty()
                ? roleSystems
                : request.systemKeys().stream()
                        .filter(s -> s != null && !s.isBlank())
                        .map(String::trim)
                        .collect(Collectors.toCollection(TreeSet::new));
        Set<String> targetSystemsToMigrate = new TreeSet<>(filterSystems);
        targetSystemsToMigrate.retainAll(roleSystems);

        // Snapshot genuine active effective pairs BEFORE any mutation (Round 8 Pillar A, Fix Q).
        PairedAccessService.EffectiveAccessResolution beforeRes = pairedAccessService.resolveEntity(user, true);

        // Delegation check against target role's exact (p, s) pairs without penalizing unselected legacy pairs.
        if (actor != null && !delegationGuard.isSuperAdmin(actor)) {
            delegationGuard.assertCanManageTargetUser(actor, user, httpRequest);
            if (PairedAccessService.SUPER_ADMIN_ROLE.equals(targetRole.getCode())) {
                Map<String, Object> denied = new LinkedHashMap<>();
                denied.put("reason", "PROTECTED_ROLE_FORBIDDEN");
                recordAuditInNewTx(actor, "ACCESS_DELEGATION_DENIED", "AUTH_USER",
                        String.valueOf(userId), "DENIED", denied, httpRequest);
                throw SecurityAdminException.forbidden("PROTECTED_ROLE_FORBIDDEN");
            }
            delegationGuard.assertCanDelegatePairs(actor, rolePerms, roleSystems,
                    "AUTH_USER", String.valueOf(userId), httpRequest);
        }

        Instant now = Instant.now();
        String actorName = actor == null ? "system" : actor.getUsername();
        long nextRevision = accessRevisionService.bumpAccessRevision(actorName);
        Set<AuthRole> existingRoles = user.getRoles() == null ? Set.of() : new LinkedHashSet<>(user.getRoles());
        Set<String> retiredSystems = new TreeSet<>();

        // 1. For every genuine active SOURCE_LEGACY_UNMIGRATED pair in beforeRes (NEVER dormant rows!):
        //    - If replaced by targetRole (rolePerms & targetSystemsToMigrate): write STATUS_REVOKED tombstone
        //      so removing targetRole later NEVER resurrects the migrated pair.
        //    - If unselected / sibling not covered by targetRole: crystallize into STATUS_ACTIVE LEGACY_COMPAT
        //      so attaching targetRole (which enables hasAnyRoleScope) NEVER silently drops unselected systems!
        for (Map.Entry<PairedAccessService.AccessPair, List<PairedAccessService.AccessSource>> entry
                : beforeRes.pairSources().entrySet()) {
            boolean isUnmigrated = entry.getValue().stream()
                    .anyMatch(src -> PairedAccessService.SOURCE_LEGACY_UNMIGRATED.equals(src.sourceKind()));
            if (!isUnmigrated) {
                continue;
            }
            String perm = entry.getKey().permissionCode();
            String sys = entry.getKey().systemKey();
            boolean replaced = rolePerms.contains(perm) && targetSystemsToMigrate.contains(sys);
            for (AuthRole existingRole : existingRoles) {
                if (existingRole == null || existingRole.getId() == null || existingRole.getPermissions() == null) {
                    continue;
                }
                boolean roleHoldsPerm = existingRole.getPermissions().stream()
                        .anyMatch(p -> p != null && perm.equals(p.getCode()));
                if (!roleHoldsPerm) {
                    continue;
                }
                String sourceId = ObsUserScopePair.boundSourceId(
                        "mig-local:" + userId + ":" + sys + ":r" + existingRole.getId() + ":" + perm);
                ObsUserScopePair row = userScopePairRepository
                        .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
                                userId, sys, perm, ObsUserScopePair.SOURCE_LEGACY_COMPAT, sourceId, existingRole.getId())
                        .orElse(null);
                if (row == null) {
                    row = ObsUserScopePair.builder()
                            .userId(userId)
                            .systemKey(sys)
                            .permissionCode(perm)
                            .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT)
                            .sourceId(sourceId)
                            .sourceRoleId(existingRole.getId())
                            .status(replaced ? ObsUserScopePair.STATUS_REVOKED : ObsUserScopePair.STATUS_ACTIVE)
                            .grantedBy(actorName)
                            .createdAt(now)
                            .revokedAt(replaced ? now : null)
                            .revokedRevision(replaced ? nextRevision : null)
                            .build();
                    userScopePairRepository.save(row);
                } else if (replaced && !ObsUserScopePair.STATUS_REVOKED.equals(row.getStatus())) {
                    row.setStatus(ObsUserScopePair.STATUS_REVOKED);
                    row.setRevokedAt(now);
                    row.setRevokedRevision(nextRevision);
                    userScopePairRepository.save(row);
                }
                if (replaced) {
                    retiredSystems.add(sys);
                }
            }
        }

        // 2. Retire any already-existing STATUS_ACTIVE LEGACY_COMPAT or LEGACY_API_DIRECT pairs covered by targetRole.
        List<ObsUserScopePair> activePairs = userScopePairRepository.findByUserIdAndStatus(userId, ObsUserScopePair.STATUS_ACTIVE);
        for (ObsUserScopePair pair : activePairs) {
            boolean isLegacyOwned = ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())
                    || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(pair.getSourceKind());
            if (isLegacyOwned
                    && rolePerms.contains(pair.getPermissionCode())
                    && targetSystemsToMigrate.contains(pair.getSystemKey())) {
                pair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                pair.setRevokedAt(now);
                pair.setRevokedRevision(nextRevision);
                userScopePairRepository.save(pair);
                retiredSystems.add(pair.getSystemKey());
            }
        }
        userScopePairRepository.flush();

        // 3. Attach targetRole to user & flush.
        Set<AuthRole> nextRoles = new LinkedHashSet<>(existingRoles);
        nextRoles.add(targetRole);
        user.setRoles(nextRoles);
        user.setAuthVersion(user.getAuthVersion() + 1);
        userRepository.saveAndFlush(user);

        // 4. Pre-cutover only: clean up obs_user_system_scope for targetSystemsToMigrate with zero remaining active legacy-owned pairs.
        if (!isMigrationCompleted() && !targetSystemsToMigrate.isEmpty()) {
            boolean deletedAnyScope = false;
            for (String sys : targetSystemsToMigrate) {
                boolean anyRemainingLegacyOwned = userScopePairRepository
                        .findByUserIdAndSystemKeyAndStatus(userId, sys, ObsUserScopePair.STATUS_ACTIVE)
                        .stream()
                        .anyMatch(p -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(p.getSourceKind())
                                || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(p.getSourceKind()));
                if (!anyRemainingLegacyOwned) {
                    userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                            .filter(row -> sys.equals(row.getSystemKey()))
                            .forEach(userSystemScopeRepository::delete);
                    deletedAnyScope = true;
                }
            }
            if (deletedAnyScope) {
                userSystemScopeRepository.flush();
            }
        }

        // 5. In-transaction loss-prevention post-check: EVERY pair effective before MUST still be effective after!
        PairedAccessService.EffectiveAccessResolution afterRes = pairedAccessService.resolveEntity(user, true);
        Set<PairedAccessService.AccessPair> lostPairs = new TreeSet<>(beforeRes.pairSources().keySet());
        lostPairs.removeAll(afterRes.pairSources().keySet());
        if (!lostPairs.isEmpty()) {
            throw SecurityAdminException.conflict("LEGACY_MIGRATION_LOSS_DETECTED",
                    Map.of("lostCount", lostPairs.size()));
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("targetUserId", userId);
        details.put("roleCode", targetRole.getCode());
        details.put("systemKeys", List.copyOf(retiredSystems));
        details.put("accessRevision", nextRevision);
        auditService.record(actor, "USER_LEGACY_MIGRATED_TO_ROLE", "AUTH_USER",
                String.valueOf(userId), "SUCCESS", details, httpRequest);
        sessionService.invalidateUserAfterCommit(userId);
        return buildEffectiveResponse(actor, user);
    }

    private UserEffectiveAccessResponse buildEffectiveResponse(CurrentUserPrincipal actor, AuthUser user) {
        PairedAccessService.EffectiveAccessResolution resolution = pairedAccessService.resolveEntity(user);
        Set<String> viewerVisibleSystems = delegationGuard.visibleAdminReadSystems(actor);

        List<UserEffectiveAccessResponse.EffectivePairEntry> pairEntries = new ArrayList<>();
        for (Map.Entry<PairedAccessService.AccessPair, List<PairedAccessService.AccessSource>> entry
                : resolution.pairSources().entrySet()) {
            if (viewerVisibleSystems != null && !viewerVisibleSystems.contains(entry.getKey().systemKey())) {
                continue;
            }
            List<AccessSourceDto> sources = entry.getValue().stream()
                    .map(src -> {
                        boolean isRevocableKind = ObsUserScopePair.SOURCE_USER_DIRECT.equals(src.sourceKind())
                                || ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(src.sourceKind())
                                || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(src.sourceKind());
                        boolean revocable = isRevocableKind && delegationGuard.canActorRevokeUserPair(
                                actor, user, entry.getKey().permissionCode(), entry.getKey().systemKey());
                        return new AccessSourceDto(src.sourceKind(), src.sourceId(),
                                src.sourceRoleId(), src.sourceRoleCode(), src.approvalRef(), revocable);
                    })
                    .toList();
            pairEntries.add(new UserEffectiveAccessResponse.EffectivePairEntry(
                    entry.getKey().permissionCode(),
                    entry.getKey().systemKey(),
                    sources));
        }

        Map<String, List<String>> scopedByPermission;
        if (viewerVisibleSystems == null) {
            scopedByPermission = resolution.systemsByPermission();
        } else {
            Map<String, List<String>> filtered = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> entry : resolution.systemsByPermission().entrySet()) {
                List<String> visibleForPerm = entry.getValue().stream()
                        .filter(viewerVisibleSystems::contains)
                        .toList();
                if (!visibleForPerm.isEmpty()) {
                    filtered.put(entry.getKey(), visibleForPerm);
                }
            }
            scopedByPermission = Map.copyOf(filtered);
        }

        List<String> legacyDirect;
        if (isMigrationCompleted()) {
            legacyDirect = resolution.pairSources().entrySet().stream()
                    .filter(entry -> entry.getValue().stream().anyMatch(src ->
                            ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(src.sourceKind())
                                    || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(src.sourceKind())))
                    .map(entry -> entry.getKey().systemKey())
                    .filter(k -> k != null && !SystemScopeBootstrap.SEEDED_MARKER.equals(k))
                    .filter(k -> viewerVisibleSystems == null || viewerVisibleSystems.contains(k))
                    .distinct()
                    .sorted()
                    .toList();
        } else {
            legacyDirect = userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(user.getId()).stream()
                    .map(com.observability.model.ObsUserSystemScope::getSystemKey)
                    .filter(k -> k != null && !SystemScopeBootstrap.SEEDED_MARKER.equals(k))
                    .filter(k -> viewerVisibleSystems == null || viewerVisibleSystems.contains(k))
                    .toList();
        }
        List<String> sortedRoleCodes = resolution.roleCodes().stream().sorted().toList();
        List<String> sortedPerms = userPermissions(user).stream().sorted().toList();
        return new UserEffectiveAccessResponse(
                resolution.userId(),
                resolution.username(),
                user.getDisplayName() != null ? user.getDisplayName() : resolution.username(),
                resolution.enabled(),
                sortedRoleCodes.contains(SystemScopeService.ADMIN_ROLE),
                accessRevisionService.currentAccessRevision(),
                accessRevisionService.currentRollupRevision(),
                sortedRoleCodes,
                sortedPerms,
                scopedByPermission,
                scopedByPermission,
                pairEntries,
                pairEntries,
                legacyDirect);
    }

    private boolean isMigrationCompleted() {
        return accessMigrationRepository != null
                && accessMigrationRepository.existsByStatus(ObsAccessMigration.STATUS_COMPLETED);
    }

    private AuthUser lockUser(Long id) {
        if (id == null) {
            throw SecurityAdminException.badRequest("USER_ID_REQUIRED");
        }
        return userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> SecurityAdminException.notFound("USER_NOT_FOUND"));
    }

    private static Set<String> userPermissions(AuthUser user) {
        Set<String> perms = new LinkedHashSet<>();
        if (user.getRoles() != null) {
            for (AuthRole role : user.getRoles()) {
                if (role != null && role.getPermissions() != null) {
                    role.getPermissions().forEach(p -> {
                        if (p != null && p.getCode() != null) {
                            perms.add(p.getCode());
                        }
                    });
                }
            }
        }
        return perms;
    }

    private String normalizePermission(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SecurityAdminException.badRequest("PERMISSION_CODE_INVALID");
        }
        String code = raw.trim().toUpperCase(Locale.ROOT);
        if (!PermissionCodes.isKnown(code)) {
            throw SecurityAdminException.badRequest("UNKNOWN_PERMISSION_CODE");
        }
        return code;
    }

    private String normalizeActiveSystem(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SecurityAdminException.badRequest("SYSTEM_KEY_INVALID");
        }
        String key = raw.trim();
        if (!pairedAccessService.isActiveRegisteredSystem(key)) {
            throw SecurityAdminException.badRequest("UNKNOWN_SYSTEM_KEY");
        }
        return key;
    }

    private static String trimToNull(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
