package com.observability.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessIdempotency;
import com.observability.model.ObsAccessPreview;
import com.observability.model.ObsDashboardTemplate;
import com.observability.model.ObsRoleDashboardBinding;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.ObsUserScopePair;
import com.observability.repository.AccessIdempotencyRepository;
import com.observability.repository.AccessPreviewRepository;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.DashboardTemplateRepository;
import com.observability.repository.RoleDashboardBindingRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.UserScopePairRepository;
import org.springframework.beans.factory.annotation.Autowired;
import com.observability.security.dto.AccessSourceDto;
import com.observability.security.dto.RoleAccessCommitRequest;
import com.observability.security.dto.RoleAccessPreviewRequest;
import com.observability.security.dto.RoleAccessPreviewResponse;
import com.observability.security.dto.RoleResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Preview-and-commit workflow for atomic role access updates (Topic 87 §4.4, A12, A13).
 */
@Service
public class RoleAccessService {

    private static final long PREVIEW_TTL_MINUTES = 15L;
    private static final String TARGET_TYPE_ROLE = "AUTH_ROLE";
    private static final String OP_ROLE_ACCESS_COMMIT = "ROLE_ACCESS_COMMIT";

    private final AuthRoleRepository roleRepository;
    private final AuthPermissionRepository permissionRepository;
    private final AuthUserRepository userRepository;
    private final RoleSystemScopeRepository roleSystemScopeRepository;
    private final UserScopePairRepository userScopePairRepository;
    private final AccessPreviewRepository previewRepository;
    private final AccessIdempotencyRepository idempotencyRepository;
    private final PairedAccessService pairedAccessService;
    private final AccessRevisionService accessRevisionService;
    private final AccessDelegationGuard delegationGuard;
    private final SecurityAuditService auditService;
    private final SecuritySessionService sessionService;
    private final ObjectMapper objectMapper;
    private RoleDashboardBindingRepository roleDashboardBindingRepository;
    private DashboardTemplateRepository dashboardTemplateRepository;

    @Autowired(required = false)
    void setRoleDashboardBindingRepository(RoleDashboardBindingRepository roleDashboardBindingRepository) {
        this.roleDashboardBindingRepository = roleDashboardBindingRepository;
    }

    @Autowired(required = false)
    void setDashboardTemplateRepository(DashboardTemplateRepository dashboardTemplateRepository) {
        this.dashboardTemplateRepository = dashboardTemplateRepository;
    }

    public RoleAccessService(AuthRoleRepository roleRepository,
                             AuthPermissionRepository permissionRepository,
                             AuthUserRepository userRepository,
                             RoleSystemScopeRepository roleSystemScopeRepository,
                             UserScopePairRepository userScopePairRepository,
                             AccessPreviewRepository previewRepository,
                             AccessIdempotencyRepository idempotencyRepository,
                             PairedAccessService pairedAccessService,
                             AccessRevisionService accessRevisionService,
                             AccessDelegationGuard delegationGuard,
                             SecurityAuditService auditService,
                             SecuritySessionService sessionService,
                             ObjectMapper objectMapper) {
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
        this.userRepository = userRepository;
        this.roleSystemScopeRepository = roleSystemScopeRepository;
        this.userScopePairRepository = userScopePairRepository;
        this.previewRepository = previewRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.pairedAccessService = pairedAccessService;
        this.accessRevisionService = accessRevisionService;
        this.delegationGuard = delegationGuard;
        this.auditService = auditService;
        this.sessionService = sessionService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public RoleAccessPreviewResponse previewAccess(CurrentUserPrincipal actor,
                                                   Long roleId,
                                                   RoleAccessPreviewRequest request,
                                                   HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("ROLE_ACCESS_PREVIEW_REQUIRED");
        }
        checkTemplateAssignPermission(actor, request.templateId(), request.priority(), roleId, httpRequest);

        AuthRole role = lockRole(roleId);
        delegationGuard.assertCanModifyRole(actor, role, httpRequest);
        if (role.isSystemRole()) {
            throw SecurityAdminException.conflict("SYSTEM_ROLE_IMMUTABLE");
        }
        checkRevision(role.getVersion(), request.expectedRevision());

        Set<String> nextPerms = normalizePermissionCodes(request.permissionCodes());
        Set<String> nextSystems = normalizeSystemKeys(request.systemKeys());

        Set<String> currentPerms = role.getPermissions() == null ? Set.of() : role.getPermissions().stream()
                .map(AuthPermission::getCode)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> currentSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                .map(ObsRoleSystemScope::getSystemKey)
                .collect(Collectors.toCollection(TreeSet::new));

        Set<PairedAccessService.AccessPair> currentPairs = cartesian(currentPerms, currentSystems);
        Set<PairedAccessService.AccessPair> nextPairs = cartesian(nextPerms, nextSystems);

        Set<String> addedPerms = new TreeSet<>(nextPerms);
        addedPerms.removeAll(currentPerms);
        Set<String> removedPerms = new TreeSet<>(currentPerms);
        removedPerms.removeAll(nextPerms);
        Set<String> addedSystems = new TreeSet<>(nextSystems);
        addedSystems.removeAll(currentSystems);
        Set<String> removedSystems = new TreeSet<>(currentSystems);
        removedSystems.removeAll(nextSystems);

        Set<PairedAccessService.AccessPair> declaredAddedPairs = new TreeSet<>(nextPairs);
        declaredAddedPairs.removeAll(currentPairs);
        Set<PairedAccessService.AccessPair> declaredRemovedPairs = new TreeSet<>(currentPairs);
        declaredRemovedPairs.removeAll(nextPairs);

        List<AuthUser> affectedUsers = userRepository.findUsersByRoleIdForUpdate(role.getId());
        PairedAccessService.MutationImpact impact = pairedAccessService.simulateRoleMutationImpact(
                role, nextPerms, nextSystems, affectedUsers, declaredRemovedPairs);

        TreeSet<PairedAccessService.AccessPair> effectiveAddedRaw = new TreeSet<>(declaredAddedPairs);
        effectiveAddedRaw.addAll(impact.effectiveAddedPairs());
        TreeSet<PairedAccessService.AccessPair> effectiveRemovedRaw = new TreeSet<>(declaredRemovedPairs);
        effectiveRemovedRaw.addAll(impact.effectiveRemovedPairs());

        // Enforce management boundary symmetrically for BOTH additions AND removals (Round 4 C & D).
        delegationGuard.assertCanDelegatePermissions(actor, addedPerms, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegatePermissions(actor, removedPerms, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegateSystems(actor, addedSystems, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegateSystems(actor, removedSystems, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegatePairSet(actor, effectiveAddedRaw, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegatePairSet(actor, effectiveRemovedRaw, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);

        // Round 6 M: Keep internal complete diff & delegation checks intact above, but project the external
        // preview response strictly through the actor's live admin read scope (visibleAdminReadSystems).
        // Write-only actors (empty read scope) receive previewId + counts without member IDs, sources, or approvalRef.
        Set<String> viewerReadSystems = delegationGuard.visibleAdminReadSystems(actor);

        List<RoleAccessPreviewResponse.AccessPairDto> addedPairs = effectiveAddedRaw.stream()
                .filter(p -> viewerReadSystems == null || viewerReadSystems.contains(p.systemKey()))
                .map(p -> new RoleAccessPreviewResponse.AccessPairDto(p.permissionCode(), p.systemKey()))
                .toList();
        List<RoleAccessPreviewResponse.AccessPairDto> removedPairs = effectiveRemovedRaw.stream()
                .filter(p -> viewerReadSystems == null || viewerReadSystems.contains(p.systemKey()))
                .map(p -> new RoleAccessPreviewResponse.AccessPairDto(p.permissionCode(), p.systemKey()))
                .toList();

        List<RoleAccessPreviewResponse.RemainingSourceImpact> remainingSources = impact.remainingSourceImpacts().stream()
                .filter(loss -> viewerReadSystems == null || viewerReadSystems.contains(loss.pair().systemKey()))
                .map(loss -> new RoleAccessPreviewResponse.RemainingSourceImpact(
                        loss.userId(),
                        loss.pair().permissionCode(),
                        loss.pair().systemKey(),
                        loss.remainingSources().stream()
                                .map(src -> new AccessSourceDto(src.sourceKind(), src.sourceId(),
                                        src.sourceRoleId(), src.sourceRoleCode(), src.approvalRef()))
                                .toList()))
                .toList();

        long currentAccessRevision = accessRevisionService.currentAccessRevision();
        String memberDigest = computeMemberDigest(affectedUsers);
        String payloadJson = canonicalPayloadJson(nextPerms, nextSystems, request.templateId(), request.priority());
        String payloadHash = sha256(payloadJson);
        Instant now = Instant.now();
        Instant expiresAt = now.plus(PREVIEW_TTL_MINUTES, ChronoUnit.MINUTES);
        String previewId = "prv-" + UUID.randomUUID();

        previewRepository.saveAndFlush(ObsAccessPreview.builder()
                .previewId(previewId)
                .actorUserId(actor == null ? 0L : actor.getUserId())
                .targetType(TARGET_TYPE_ROLE)
                .targetId(String.valueOf(role.getId()))
                .expectedRevision(role.getVersion())
                .memberDigest(memberDigest)
                .payloadHash(payloadHash)
                .payloadJson(payloadJson)
                .createdAt(now)
                .expiresAt(expiresAt)
                .build());

        return new RoleAccessPreviewResponse(
                previewId,
                role.getId(),
                role.getCode(),
                role.getVersion(),
                currentAccessRevision,
                affectedUsers.size(),
                addedPairs,
                removedPairs,
                remainingSources,
                expiresAt);
    }

    @Transactional
    public RoleResponse commitAccess(CurrentUserPrincipal actor,
                                     Long roleId,
                                     RoleAccessCommitRequest request,
                                     HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("ROLE_ACCESS_COMMIT_REQUIRED");
        }
        if (request.requestId() == null || request.requestId().isBlank()) {
            throw SecurityAdminException.badRequest("REQUEST_ID_REQUIRED");
        }
        if (request.previewId() == null || request.previewId().isBlank()) {
            throw SecurityAdminException.badRequest("PREVIEW_ID_REQUIRED");
        }
        checkTemplateAssignPermission(actor, request.templateId(), request.priority(), roleId, httpRequest);

        String requestId = request.requestId().trim();
        Set<String> nextPerms = normalizePermissionCodes(request.permissionCodes());
        Set<String> nextSystems = normalizeSystemKeys(request.systemKeys());
        String payloadJson = canonicalPayloadJson(nextPerms, nextSystems, request.templateId(), request.priority());
        String payloadHash = sha256(payloadJson);
        Long actorId = actor == null ? 0L : actor.getUserId();

        // 1. Idempotency check (A12, Round 6 L): same actor+operation+target+payload -> zero-write replay
        // RE-PROJECTED against actor's live DB read scope (so revoked read systems never leak on replay,
        // and later-granted systems never inflate the historical receipt).
        Optional<ObsAccessIdempotency> existingIdem = idempotencyRepository.findById(requestId);
        if (existingIdem.isPresent()) {
            ObsAccessIdempotency idem = existingIdem.get();
            if (!Objects.equals(idem.getActorUserId(), actorId)) {
                throw SecurityAdminException.forbidden("IDEMPOTENCY_ACTOR_MISMATCH");
            }
            if (!OP_ROLE_ACCESS_COMMIT.equals(idem.getOperation())
                    || !Objects.equals(idem.getPayloadHash(), payloadHash)
                    || !Objects.equals(idem.getTargetId(), String.valueOf(roleId))) {
                throw SecurityAdminException.conflict("IDEMPOTENCY_CONFLICT");
            }
            if (actor != null && !delegationGuard.actorHoldsLivePermission(actor, PermissionCodes.OBS_ROLE_WRITE)) {
                throw SecurityAdminException.forbidden("DELEGATION_SCOPE_EXCEEDED");
            }
            return projectRoleResponseForActor(actor, deserializeRoleResponse(idem.getResponseJson()));
        }

        // 2. Preview validation (A13): actor, target, expiry, payload hash, version, and member digest.
        ObsAccessPreview preview = previewRepository.findById(request.previewId().trim())
                .orElseThrow(() -> SecurityAdminException.conflict("PREVIEW_NOT_FOUND"));
        if (!Objects.equals(preview.getActorUserId(), actorId)) {
            throw SecurityAdminException.forbidden("PREVIEW_ACTOR_MISMATCH");
        }
        if (!TARGET_TYPE_ROLE.equals(preview.getTargetType())
                || !Objects.equals(preview.getTargetId(), String.valueOf(roleId))) {
            throw SecurityAdminException.conflict("PREVIEW_TARGET_MISMATCH");
        }
        Instant now = Instant.now();
        if (preview.getExpiresAt().isBefore(now)) {
            throw SecurityAdminException.conflict("PREVIEW_EXPIRED");
        }
        if (!Objects.equals(preview.getPayloadHash(), payloadHash)) {
            throw SecurityAdminException.conflict("PREVIEW_PAYLOAD_MISMATCH");
        }

        AuthRole role = lockRole(roleId);
        delegationGuard.assertCanModifyRole(actor, role, httpRequest);
        if (role.isSystemRole()) {
            throw SecurityAdminException.conflict("SYSTEM_ROLE_IMMUTABLE");
        }
        checkRevision(role.getVersion(), request.expectedRevision());
        if (preview.getExpectedRevision() != role.getVersion()) {
            throw SecurityAdminException.conflict("SECURITY_VERSION_CONFLICT",
                    Map.of("expectedVersion", role.getVersion(), "providedVersion", preview.getExpectedRevision()));
        }

        List<AuthUser> affectedUsers = userRepository.findUsersByRoleIdForUpdate(role.getId());
        String currentMemberDigest = computeMemberDigest(affectedUsers);
        if (!Objects.equals(preview.getMemberDigest(), currentMemberDigest)) {
            throw SecurityAdminException.conflict("PREVIEW_STALE_MEMBERS");
        }

        // Re-verify delegation symmetrically (additions AND removals) against actor's live DB revision on commit (R1, C, D).
        Set<String> currentPerms = role.getPermissions() == null ? Set.of() : role.getPermissions().stream()
                .map(AuthPermission::getCode)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> currentSystems = roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                .map(ObsRoleSystemScope::getSystemKey)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> addedPerms = new TreeSet<>(nextPerms);
        addedPerms.removeAll(currentPerms);
        Set<String> removedPerms = new TreeSet<>(currentPerms);
        removedPerms.removeAll(nextPerms);
        Set<String> addedSystems = new TreeSet<>(nextSystems);
        addedSystems.removeAll(currentSystems);
        Set<String> removedSystems = new TreeSet<>(currentSystems);
        removedSystems.removeAll(nextSystems);

        Set<PairedAccessService.AccessPair> currentPairs = cartesian(currentPerms, currentSystems);
        Set<PairedAccessService.AccessPair> nextPairs = cartesian(nextPerms, nextSystems);
        Set<PairedAccessService.AccessPair> declaredAddedPairs = new TreeSet<>(nextPairs);
        declaredAddedPairs.removeAll(currentPairs);
        Set<PairedAccessService.AccessPair> declaredRemovedPairs = new TreeSet<>(currentPairs);
        declaredRemovedPairs.removeAll(nextPairs);

        PairedAccessService.MutationImpact commitImpact = pairedAccessService.simulateRoleMutationImpact(
                role, nextPerms, nextSystems, affectedUsers, declaredRemovedPairs);
        TreeSet<PairedAccessService.AccessPair> effectiveAddedPairs = new TreeSet<>(declaredAddedPairs);
        effectiveAddedPairs.addAll(commitImpact.effectiveAddedPairs());
        TreeSet<PairedAccessService.AccessPair> effectiveRemovedPairs = new TreeSet<>(declaredRemovedPairs);
        effectiveRemovedPairs.addAll(commitImpact.effectiveRemovedPairs());

        delegationGuard.assertCanDelegatePermissions(actor, addedPerms, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegatePermissions(actor, removedPerms, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegateSystems(actor, addedSystems, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegateSystems(actor, removedSystems, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegatePairSet(actor, effectiveAddedPairs, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);
        delegationGuard.assertCanDelegatePairSet(actor, effectiveRemovedPairs, TARGET_TYPE_ROLE, String.valueOf(roleId), httpRequest);

        // 3. Atomic update: role permissions + role system scope + revoke invalidated LEGACY_COMPAT pairs.
        LinkedHashSet<AuthPermission> resolvedPerms = new LinkedHashSet<>();
        for (String code : nextPerms) {
            AuthPermission perm = permissionRepository.findById(code)
                    .orElseThrow(() -> SecurityAdminException.badRequest("UNKNOWN_PERMISSION_CODE"));
            resolvedPerms.add(perm);
        }
        role.setPermissions(resolvedPerms);
        role.setUpdatedAt(now);
        AuthRole savedRole = roleRepository.saveAndFlush(role);

        roleSystemScopeRepository.deleteByRoleId(savedRole.getId());
        roleSystemScopeRepository.flush();
        String actorName = actor == null ? "system" : actor.getUsername();
        for (String sys : nextSystems) {
            roleSystemScopeRepository.save(ObsRoleSystemScope.builder()
                    .roleId(savedRole.getId())
                    .systemKey(sys)
                    .grantedBy(actorName)
                    .createdAt(now)
                    .build());
        }
        roleSystemScopeRepository.flush();

        long nextAccessRevision = accessRevisionService.bumpAccessRevision(actorName);

        // Revoke LEGACY_COMPAT rows tied to this role for permissions removed from the role (A06).
        List<ObsUserScopePair> activeLegacyForRole = userScopePairRepository
                .findBySourceRoleIdAndStatus(savedRole.getId(), ObsUserScopePair.STATUS_ACTIVE);
        for (ObsUserScopePair pair : activeLegacyForRole) {
            if (ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())
                    && !nextPerms.contains(pair.getPermissionCode())) {
                pair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                pair.setRevokedAt(now);
                pair.setRevokedRevision(nextAccessRevision);
                userScopePairRepository.save(pair);
            }
        }
        userScopePairRepository.flush();

        LinkedHashSet<Long> affectedIds = new LinkedHashSet<>();
        for (AuthUser user : affectedUsers) {
            user.setAuthVersion(user.getAuthVersion() + 1);
            userRepository.save(user);
            affectedIds.add(user.getId());
        }
        userRepository.flush();

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("roleCode", savedRole.getCode());
        auditDetails.put("permissionCodes", nextPerms);
        auditDetails.put("systemKeys", nextSystems);
        auditDetails.put("previewId", preview.getPreviewId());
        auditDetails.put("accessRevision", nextAccessRevision);
        auditDetails.put("affectedUserCount", affectedIds.size());
        auditDetails.put("addedCount", effectiveAddedPairs.size());
        auditDetails.put("lostCount", effectiveRemovedPairs.size());
        auditDetails.put("version", savedRole.getVersion());
        // Failure here rolls back the entire transaction (A12).
        auditService.record(actor, "ROLE_ACCESS_REPLACED", TARGET_TYPE_ROLE,
                String.valueOf(savedRole.getId()), "SUCCESS", auditDetails, httpRequest);

        Long boundTemplateId = null;
        String boundTemplateCode = null;
        Integer boundPriority = null;
        if (request.templateId() != null && roleDashboardBindingRepository != null && dashboardTemplateRepository != null) {
            ObsDashboardTemplate tpl = dashboardTemplateRepository.findById(request.templateId())
                    .orElseThrow(() -> SecurityAdminException.notFound("TEMPLATE_NOT_FOUND"));
            if (!ObsDashboardTemplate.STATUS_PUBLISHED.equals(tpl.getStatus()) || tpl.getPublishedVersion() <= 0) {
                throw SecurityAdminException.conflict("TEMPLATE_NOT_PUBLISHED");
            }
            int priority = request.priority() == null ? 0 : request.priority();
            if (priority < 0) {
                throw SecurityAdminException.badRequest("INVALID_PRIORITY");
            }
            ObsRoleDashboardBinding binding = roleDashboardBindingRepository.findByRoleId(savedRole.getId())
                    .orElseGet(() -> ObsRoleDashboardBinding.builder().roleId(savedRole.getId()).build());
            binding.setTemplateId(tpl.getId());
            binding.setPriority(priority);
            binding.setUpdatedBy(actorName);
            binding.setUpdatedAt(now);
            roleDashboardBindingRepository.saveAndFlush(binding);
            boundTemplateId = tpl.getId();
            boundTemplateCode = tpl.getCode();
            boundPriority = priority;
        } else if (roleDashboardBindingRepository != null && dashboardTemplateRepository != null) {
            Optional<ObsRoleDashboardBinding> existingBinding = roleDashboardBindingRepository.findByRoleId(savedRole.getId());
            if (existingBinding.isPresent()) {
                boundTemplateId = existingBinding.get().getTemplateId();
                boundPriority = existingBinding.get().getPriority();
                boundTemplateCode = dashboardTemplateRepository.findById(boundTemplateId)
                        .map(ObsDashboardTemplate::getCode).orElse(null);
            }
        }

        RoleResponse rawResponse = RoleResponse.from(
                savedRole,
                affectedUsers.size(),
                new ArrayList<>(nextSystems),
                nextAccessRevision,
                boundTemplateId,
                boundTemplateCode,
                boundPriority);
        RoleResponse projectedResponse = projectRoleResponseForActor(actor, rawResponse);

        idempotencyRepository.saveAndFlush(ObsAccessIdempotency.builder()
                .requestId(requestId)
                .actorUserId(actorId)
                .operation(OP_ROLE_ACCESS_COMMIT)
                .targetId(String.valueOf(savedRole.getId()))
                .payloadHash(payloadHash)
                .responseJson(serializeRoleResponse(projectedResponse))
                .createdAt(now)
                .build());

        sessionService.invalidateUsersAfterCommit(affectedIds);
        return projectedResponse;
    }

    private RoleResponse projectRoleResponseForActor(CurrentUserPrincipal actor, RoleResponse raw) {
        if (raw == null) {
            return null;
        }
        Set<String> viewerSystems = delegationGuard.visibleAdminReadSystems(actor);
        if (viewerSystems == null) {
            return raw;
        }
        List<String> projectedSystems = raw.systemKeys() == null ? List.of()
                : raw.systemKeys().stream()
                .filter(viewerSystems::contains)
                .sorted()
                .distinct()
                .toList();
        return new RoleResponse(
                raw.id(),
                raw.code(),
                raw.name(),
                raw.description(),
                raw.systemRole(),
                raw.version(),
                raw.permissions(),
                raw.userCount(),
                raw.permissionCount(),
                projectedSystems,
                raw.accessRevision(),
                raw.dashboardTemplateId(),
                raw.dashboardTemplateCode(),
                raw.dashboardTemplatePriority());
    }

    private void checkTemplateAssignPermission(CurrentUserPrincipal actor,
                                               Long templateId,
                                               Integer priority,
                                               Long roleId,
                                               HttpServletRequest httpRequest) {
        if ((templateId != null || priority != null)
                && (actor == null || !delegationGuard.actorHoldsLivePermission(actor, PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN))) {
            auditService.record(actor, "ACCESS_DELEGATION_DENIED", TARGET_TYPE_ROLE,
                    roleId == null ? null : String.valueOf(roleId), "DENIED",
                    Map.of("reason", "TEMPLATE_ASSIGN_FORBIDDEN"), httpRequest);
            throw SecurityAdminException.forbidden("TEMPLATE_ASSIGN_FORBIDDEN");
        }
    }

    private AuthRole lockRole(Long id) {
        if (id == null) {
            throw SecurityAdminException.badRequest("ROLE_ID_REQUIRED");
        }
        return roleRepository.findByIdForUpdate(id)
                .orElseThrow(() -> SecurityAdminException.notFound("ROLE_NOT_FOUND"));
    }

    private void checkRevision(long current, Long expected) {
        if (expected == null) {
            throw SecurityAdminException.badRequest("VERSION_REQUIRED");
        }
        if (current != expected) {
            throw SecurityAdminException.conflict("SECURITY_VERSION_CONFLICT",
                    Map.of("expectedVersion", current, "providedVersion", expected));
        }
    }

    private Set<String> normalizePermissionCodes(Collection<String> rawCodes) {
        if (rawCodes == null) {
            throw SecurityAdminException.badRequest("PERMISSION_CODES_REQUIRED");
        }
        TreeSet<String> normalized = new TreeSet<>();
        for (String raw : rawCodes) {
            if (raw == null || raw.isBlank()) {
                throw SecurityAdminException.badRequest("PERMISSION_CODE_INVALID");
            }
            String code = raw.trim().toUpperCase(Locale.ROOT);
            if (!PermissionCodes.isKnown(code)) {
                throw SecurityAdminException.badRequest("UNKNOWN_PERMISSION_CODE");
            }
            if (!normalized.add(code)) {
                throw SecurityAdminException.badRequest("PERMISSION_CODES_DUPLICATE");
            }
        }
        return normalized;
    }

    private Set<String> normalizeSystemKeys(Collection<String> rawSystems) {
        if (rawSystems == null) {
            return Set.of();
        }
        TreeSet<String> normalized = new TreeSet<>();
        for (String raw : rawSystems) {
            if (raw == null || raw.isBlank()) {
                throw SecurityAdminException.badRequest("SYSTEM_KEY_INVALID");
            }
            String key = raw.trim();
            if (!pairedAccessService.isActiveRegisteredSystem(key)) {
                throw SecurityAdminException.badRequest("UNKNOWN_SYSTEM_KEY");
            }
            if (!normalized.add(key)) {
                throw SecurityAdminException.badRequest("SYSTEM_KEYS_DUPLICATE");
            }
        }
        return normalized;
    }

    private static Set<PairedAccessService.AccessPair> cartesian(Set<String> perms, Set<String> systems) {
        TreeSet<PairedAccessService.AccessPair> pairs = new TreeSet<>();
        for (String p : perms) {
            for (String s : systems) {
                pairs.add(new PairedAccessService.AccessPair(p, s));
            }
        }
        return pairs;
    }

    private String computeMemberDigest(List<AuthUser> members) {
        List<String> tokens = members.stream()
                .sorted(Comparator.comparing(AuthUser::getId))
                .map(u -> u.getId() + ":" + u.getAuthVersion() + ":" + u.isEnabled()
                        + ":" + String.join("|", pairedAccessService.unmigratedLegacySystems(u)))
                .toList();
        return sha256(String.join(",", tokens));
    }

    private String canonicalPayloadJson(Set<String> perms, Set<String> systems, Long templateId, Integer priority) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("permissionCodes", new ArrayList<>(perms));
        payload.put("systemKeys", new ArrayList<>(systems));
        payload.put("templateId", templateId);
        payload.put("priority", priority);
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize preview payload", ex);
        }
    }

    private String serializeRoleResponse(RoleResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize idempotency response", ex);
        }
    }

    private RoleResponse deserializeRoleResponse(String json) {
        try {
            return objectMapper.readValue(json, RoleResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot deserialize idempotency response", ex);
        }
    }

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
