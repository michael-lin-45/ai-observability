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

        Instant now = Instant.now();
        String actorName = actor == null ? "system" : actor.getUsername();
        String sourceId = "direct:" + userId + ":" + permissionCode + ":" + systemKey;
        ObsUserScopePair pair = userScopePairRepository
                .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
                        userId, systemKey, permissionCode, ObsUserScopePair.SOURCE_USER_DIRECT, sourceId, 0L)
                .orElse(null);
        if (pair == null) {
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
        } else {
            pair.setStatus(ObsUserScopePair.STATUS_ACTIVE);
            pair.setGrantedBy(actorName);
            pair.setApprovalRef(trimToNull(request.approvalRef(), 128));
            pair.setRevokedAt(null);
            pair.setRevokedRevision(null);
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
        // 1. Validate inputs before auth/matching; treat blank sourceKind/sourceId as unspecified.
        String permissionCode = normalizePermission(rawPermissionCode);
        String systemKey = rawSystemKey == null ? "" : rawSystemKey.trim();
        if (systemKey.isEmpty()) {
            throw SecurityAdminException.badRequest("SYSTEM_KEY_INVALID");
        }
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

        // 2. Authorization check FIRST (403 before 409/404!).
        delegationGuard.assertCanRevokeUserPair(actor, userId, permissionCode, systemKey, httpRequest);

        AuthUser user = lockUser(userId);

        // 3. Match ONLY STATUS_ACTIVE revocable user pairs (USER_DIRECT, LEGACY_COMPAT, LEGACY_API_DIRECT).
        List<ObsUserScopePair> activePairs = userScopePairRepository.findByUserIdAndStatus(userId, ObsUserScopePair.STATUS_ACTIVE);
        List<ObsUserScopePair> matched = new ArrayList<>();
        for (ObsUserScopePair pair : activePairs) {
            String kind = pair.getSourceKind();
            boolean isRevocableUserPair = ObsUserScopePair.SOURCE_USER_DIRECT.equals(kind)
                    || ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(kind)
                    || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(kind);
            if (!isRevocableUserPair) {
                continue;
            }
            if (!permissionCode.equals(pair.getPermissionCode()) || !systemKey.equals(pair.getSystemKey())) {
                continue;
            }
            if (sourceKind != null && !sourceKind.equals(kind)) {
                continue;
            }
            if (sourceId != null && !sourceId.equals(pair.getSourceId())) {
                continue;
            }
            matched.add(pair);
        }

        // 4. Not found -> 404 with zero mutation or revision bump.
        if (matched.isEmpty()) {
            throw SecurityAdminException.notFound("SCOPE_PAIR_NOT_FOUND");
        }

        // 5. Ambiguous match -> persist denied audit in REQUIRES_NEW and throw HTTP 409 with zero mutation.
        if (matched.size() > 1) {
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
                    Map.of("reason", "SCOPE_SOURCE_AMBIGUOUS", "candidateCount", matched.size()));
        }

        // 6. Single exact match -> revoke that exact row.
        ObsUserScopePair targetPair = matched.get(0);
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

        // Round 7 Pillar 1: After revoking a LEGACY_COMPAT or LEGACY_API_DIRECT row, if NO other
        // STATUS_ACTIVE legacy-owned row remains on (userId, systemKey), delete obs_user_system_scope cleanly
        // regardless of hasAnyRoleScope/migrationCompleted (the STATUS_REVOKED row marks it paired-managed).
        if (revokedLegacyOwned) {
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

        Set<AuthRole> nextRoles = new LinkedHashSet<>(user.getRoles() == null ? Set.of() : user.getRoles());
        nextRoles.add(targetRole);
        delegationGuard.assertCanAssignRoles(actor, user, nextRoles, httpRequest);

        Set<String> rolePerms = targetRole.getPermissions() == null ? Set.of() : targetRole.getPermissions().stream()
                .map(AuthPermission::getCode)
                .collect(Collectors.toSet());
        Set<String> roleSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(targetRole.getId()).stream()
                .map(ObsRoleSystemScope::getSystemKey)
                .collect(Collectors.toSet());
        Set<String> filterSystems = request.systemKeys() == null || request.systemKeys().isEmpty()
                ? roleSystems
                : request.systemKeys().stream().map(String::trim).collect(Collectors.toSet());

        Instant now = Instant.now();
        String actorName = actor == null ? "system" : actor.getUsername();
        long nextRevision = accessRevisionService.bumpAccessRevision(actorName);

        // Attach role & retire superseded LEGACY_COMPAT and LEGACY_API_DIRECT pairs atomically (87 §3.2, Round 7 Pillar 1).
        user.setRoles(nextRoles);
        Set<String> retiredSystems = new TreeSet<>();
        List<ObsUserScopePair> activePairs = userScopePairRepository.findByUserIdAndStatus(userId, ObsUserScopePair.STATUS_ACTIVE);
        for (ObsUserScopePair pair : activePairs) {
            boolean isLegacyOwned = ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())
                    || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(pair.getSourceKind());
            if (isLegacyOwned
                    && rolePerms.contains(pair.getPermissionCode())
                    && roleSystems.contains(pair.getSystemKey())
                    && filterSystems.contains(pair.getSystemKey())) {
                pair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                pair.setRevokedAt(now);
                pair.setRevokedRevision(nextRevision);
                userScopePairRepository.save(pair);
                retiredSystems.add(pair.getSystemKey());
            }
        }
        userScopePairRepository.flush();

        // Clean up obs_user_system_scope for any retired system with zero remaining active legacy-owned pairs.
        if (!retiredSystems.isEmpty()) {
            boolean deletedAnyScope = false;
            for (String retiredSys : retiredSystems) {
                boolean anyRemainingLegacyOwned = userScopePairRepository
                        .findByUserIdAndSystemKeyAndStatus(userId, retiredSys, ObsUserScopePair.STATUS_ACTIVE)
                        .stream()
                        .anyMatch(p -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(p.getSourceKind())
                                || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(p.getSourceKind()));
                if (!anyRemainingLegacyOwned) {
                    userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                            .filter(row -> retiredSys.equals(row.getSystemKey()))
                            .forEach(userSystemScopeRepository::delete);
                    deletedAnyScope = true;
                }
            }
            if (deletedAnyScope) {
                userSystemScopeRepository.flush();
            }
        }

        user.setAuthVersion(user.getAuthVersion() + 1);
        userRepository.saveAndFlush(user);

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

        List<String> legacyDirect = userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(user.getId()).stream()
                .map(com.observability.model.ObsUserSystemScope::getSystemKey)
                .filter(k -> k != null && !SystemScopeBootstrap.SEEDED_MARKER.equals(k))
                .filter(k -> viewerVisibleSystems == null || viewerVisibleSystems.contains(k))
                .toList();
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
