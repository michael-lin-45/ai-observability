package com.observability.security;

import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsDashboardTemplate;
import com.observability.model.ObsRoleDashboardBinding;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.ObsUserScopePair;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.DashboardTemplateRepository;
import com.observability.repository.RoleDashboardBindingRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.security.dto.PageResponse;
import com.observability.security.dto.PermissionResponse;
import com.observability.security.dto.RoleCreateRequest;
import com.observability.security.dto.RolePermissionsRequest;
import com.observability.security.dto.RoleResponse;
import com.observability.security.dto.RoleUpdateRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Transactional custom-role and fixed-permission-catalog management. */
@Service
public class RoleAdminService {

    private static final Pattern ROLE_CODE = Pattern.compile("[A-Z][A-Z0-9_]{2,63}");
    private final AuthRoleRepository roleRepository;
    private final AuthPermissionRepository permissionRepository;
    private final AuthUserRepository userRepository;
    private final SecurityAuditService auditService;
    private final SecuritySessionService sessionService;
    private RoleSystemScopeRepository roleSystemScopeRepository;
    private UserScopePairRepository userScopePairRepository;
    private AccessRevisionService accessRevisionService;
    private AccessDelegationGuard delegationGuard;
    private PairedAccessService pairedAccessService;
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

    @Autowired(required = false)
    void setRoleSystemScopeRepository(RoleSystemScopeRepository roleSystemScopeRepository) {
        this.roleSystemScopeRepository = roleSystemScopeRepository;
    }

    @Autowired(required = false)
    void setUserScopePairRepository(UserScopePairRepository userScopePairRepository) {
        this.userScopePairRepository = userScopePairRepository;
    }

    @Autowired(required = false)
    void setAccessRevisionService(AccessRevisionService accessRevisionService) {
        this.accessRevisionService = accessRevisionService;
    }

    @Autowired(required = false)
    void setDelegationGuard(AccessDelegationGuard delegationGuard) {
        this.delegationGuard = delegationGuard;
    }

    @Autowired(required = false)
    void setPairedAccessService(PairedAccessService pairedAccessService) {
        this.pairedAccessService = pairedAccessService;
    }

    public RoleAdminService(AuthRoleRepository roleRepository,
                            AuthPermissionRepository permissionRepository,
                            AuthUserRepository userRepository,
                            SecurityAuditService auditService,
                            SecuritySessionService sessionService) {
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.sessionService = sessionService;
    }

    @Transactional(readOnly = true)
    public PageResponse<RoleResponse> listRoles(int page, int size, String code) {
        return listRoles(null, page, size, code);
    }

    @Transactional(readOnly = true)
    public PageResponse<RoleResponse> listRoles(CurrentUserPrincipal actor, int page, int size, String code) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 200);
        PageRequest request = PageRequest.of(safePage, safeSize,
                Sort.by(Sort.Order.asc("code"), Sort.Order.asc("id")));
        Page<AuthRole> result;
        if (code == null || code.isBlank()) {
            result = roleRepository.findAll(request);
        } else {
            // The role catalog is small and this keeps sorting/filter semantics
            // deterministic across H2/MySQL while avoiding a broad query API.
            List<AuthRole> filtered = roleRepository.findAll(Sort.by(Sort.Order.asc("code"), Sort.Order.asc("id"))).stream()
                    .filter(role -> role.getCode() != null && role.getCode().contains(code.trim().toUpperCase(Locale.ROOT)))
                    .toList();
            int from = Math.min(safePage * safeSize, filtered.size());
            int to = Math.min(from + safeSize, filtered.size());
            List<RoleResponse> content = filtered.subList(from, to).stream()
                    .map(role -> toResponse(actor, role)).toList();
            int totalPages = filtered.isEmpty() ? 0 : (filtered.size() + safeSize - 1) / safeSize;
            return new PageResponse<>(content, safePage, safeSize, filtered.size(), totalPages,
                    "code:asc,id:asc");
        }
        List<RoleResponse> content = result.getContent().stream()
                .map(role -> toResponse(actor, role)).toList();
        return new PageResponse<>(content, result.getNumber(), result.getSize(), result.getTotalElements(),
                result.getTotalPages(), "code:asc,id:asc");
    }

    @Transactional(readOnly = true)
    public List<PermissionResponse> listPermissions() {
        Map<String, AuthPermission> byCode = new LinkedHashMap<>();
        permissionRepository.findAllById(PermissionCodes.ORDERED)
                .forEach(permission -> byCode.put(permission.getCode(), permission));
        return PermissionCodes.ORDERED.stream()
                .map(code -> byCode.get(code))
                .map(permission -> {
                    if (permission == null) {
                        throw new IllegalStateException("permission catalog is incomplete");
                    }
                    return PermissionResponse.from(permission);
                })
                .toList();
    }

    @Transactional
    public RoleResponse createRole(CurrentUserPrincipal actor, RoleCreateRequest request,
                                   HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("ROLE_REQUEST_REQUIRED");
        }
        String code = normalizeRoleCode(request.code());
        String name = requireName(request.name());
        if (roleRepository.findByCode(code).isPresent()) {
            throw SecurityAdminException.conflict("ROLE_CODE_ALREADY_EXISTS");
        }
        Set<String> permissionCodes = normalizePermissionCodes(request.permissionCodes(), true);
        Set<String> systemKeys = normalizeSystemKeys(request.systemKeys());
        if (delegationGuard != null) {
            delegationGuard.assertCanDelegatePairs(actor, permissionCodes, systemKeys, "AUTH_ROLE", code, httpRequest);
        }
        LinkedHashSet<AuthPermission> permissions = resolvePermissions(permissionCodes);
        Instant now = Instant.now();
        AuthRole role = AuthRole.builder()
                .code(code)
                .name(name)
                .description(normalizeDescription(request.description()))
                .systemRole(false)
                .createdAt(now)
                .updatedAt(now)
                .permissions(permissions)
                .build();
        AuthRole saved = roleRepository.saveAndFlush(role);
        if (roleSystemScopeRepository != null && !systemKeys.isEmpty()) {
            String actorName = actor == null ? "system" : actor.getUsername();
            for (String systemKey : systemKeys) {
                roleSystemScopeRepository.save(ObsRoleSystemScope.builder()
                        .roleId(saved.getId())
                        .systemKey(systemKey)
                        .grantedBy(actorName)
                        .createdAt(now)
                        .build());
            }
            roleSystemScopeRepository.flush();
        }
        if (accessRevisionService != null) {
            accessRevisionService.bumpAccessRevision(actor == null ? "system" : actor.getUsername());
        }
        auditService.record(actor, "ROLE_CREATED", "AUTH_ROLE", String.valueOf(saved.getId()), "SUCCESS",
                details("roleCode", code, "permissionCodes", permissionCodes, "systemKeys", systemKeys), httpRequest);
        return toResponse(actor, saved);
    }

    @Transactional
    public RoleResponse updateRole(CurrentUserPrincipal actor, Long id, RoleUpdateRequest request,
                                   HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("ROLE_REQUEST_REQUIRED");
        }
        AuthRole role = lockRole(id);
        if (delegationGuard != null) {
            delegationGuard.assertCanManageRoleMetadata(actor, role, httpRequest);
        }
        checkVersion(role.getVersion(), request.version());
        if (role.isSystemRole()) {
            throw SecurityAdminException.conflict("SYSTEM_ROLE_IMMUTABLE");
        }
        if (request.code() != null && !role.getCode().equals(normalizeRoleCode(request.code()))) {
            throw SecurityAdminException.conflict("ROLE_CODE_IMMUTABLE");
        }
        role.setName(requireName(request.name()));
        role.setDescription(normalizeDescription(request.description()));
        AuthRole saved = roleRepository.saveAndFlush(role);
        auditService.record(actor, "ROLE_UPDATED", "AUTH_ROLE", String.valueOf(saved.getId()), "SUCCESS",
                details("roleCode", saved.getCode(), "version", saved.getVersion()), httpRequest);
        return toResponse(actor, saved);
    }

    @Transactional
    public void deleteRole(CurrentUserPrincipal actor, Long id, Long version, HttpServletRequest httpRequest) {
        AuthRole role = lockRole(id);
        if (delegationGuard != null) {
            delegationGuard.assertCanDeleteRole(actor, role, httpRequest);
        }
        checkVersion(role.getVersion(), version);
        if (role.isSystemRole()) {
            throw SecurityAdminException.conflict("SYSTEM_ROLE_IMMUTABLE");
        }
        long referenceCount = userRepository.countByRoles_Id(role.getId());
        if (referenceCount > 0) {
            throw SecurityAdminException.conflict("ROLE_REFERENCED",
                    Map.of("referenceCount", referenceCount));
        }
        if (roleSystemScopeRepository != null) {
            roleSystemScopeRepository.deleteByRoleId(role.getId());
            roleSystemScopeRepository.flush();
        }
        roleRepository.delete(role);
        roleRepository.flush();
        if (accessRevisionService != null) {
            accessRevisionService.bumpAccessRevision(actor == null ? "system" : actor.getUsername());
        }
        auditService.record(actor, "ROLE_DELETED", "AUTH_ROLE", String.valueOf(id), "SUCCESS",
                details("roleCode", role.getCode(), "version", version), httpRequest);
    }

    @Transactional
    public RoleResponse updatePermissions(CurrentUserPrincipal actor, Long id, RolePermissionsRequest request,
                                          HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("ROLE_PERMISSION_REQUEST_REQUIRED");
        }
        AuthRole role = lockRole(id);
        if (delegationGuard != null) {
            delegationGuard.assertCanModifyRole(actor, role, httpRequest);
        }
        if (role.isSystemRole()) {
            throw SecurityAdminException.conflict("SYSTEM_ROLE_IMMUTABLE");
        }
        checkVersion(role.getVersion(), request.version());
        Set<String> permissionCodes = normalizePermissionCodes(request.permissionCodes(), false);
        Set<String> currentPermissionCodes = role.getPermissions() == null ? Set.of() : role.getPermissions().stream()
                .map(AuthPermission::getCode)
                .collect(java.util.stream.Collectors.toSet());
        List<AuthUser> affectedUsers = userRepository.findUsersByRoleIdForUpdate(role.getId());
        if (delegationGuard != null) {
            Set<String> addedPermissions = new LinkedHashSet<>(permissionCodes);
            addedPermissions.removeAll(currentPermissionCodes);
            Set<String> removedPermissions = new LinkedHashSet<>(currentPermissionCodes);
            removedPermissions.removeAll(permissionCodes);
            Set<String> currentSystems = roleSystemScopeRepository == null
                    ? Set.of()
                    : roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                    .map(ObsRoleSystemScope::getSystemKey)
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            if (!addedPermissions.isEmpty()) {
                delegationGuard.assertCanDelegatePairs(actor, addedPermissions, currentSystems,
                        "AUTH_ROLE", String.valueOf(id), httpRequest);
            }
            if (!removedPermissions.isEmpty()) {
                delegationGuard.assertCanDelegatePairs(actor, removedPermissions, currentSystems,
                        "AUTH_ROLE", String.valueOf(id), httpRequest);
            }
            if (pairedAccessService != null && !affectedUsers.isEmpty()) {
                PairedAccessService.MutationImpact impact = pairedAccessService.simulateRoleMutationImpact(
                        role, permissionCodes, currentSystems, affectedUsers, Set.of());
                if (!impact.effectiveAddedPairs().isEmpty()) {
                    delegationGuard.assertCanDelegatePairSet(actor, impact.effectiveAddedPairs(),
                            "AUTH_ROLE", String.valueOf(id), httpRequest);
                }
                if (!impact.effectiveRemovedPairs().isEmpty()) {
                    delegationGuard.assertCanDelegatePairSet(actor, impact.effectiveRemovedPairs(),
                            "AUTH_ROLE", String.valueOf(id), httpRequest);
                }
            }
        }
        if (currentPermissionCodes.equals(permissionCodes)) {
            return toResponse(actor, role);
        }
        LinkedHashSet<AuthPermission> permissions = resolvePermissions(permissionCodes);
        role.setPermissions(permissions);
        AuthRole saved = roleRepository.saveAndFlush(role);
        long nextAccessRevision = accessRevisionService == null ? 0L
                : accessRevisionService.bumpAccessRevision(actor == null ? "system" : actor.getUsername());
        if (userScopePairRepository != null) {
            Instant now = Instant.now();
            List<ObsUserScopePair> activeLegacy = userScopePairRepository
                    .findBySourceRoleIdAndStatus(saved.getId(), ObsUserScopePair.STATUS_ACTIVE);
            for (ObsUserScopePair pair : activeLegacy) {
                if (ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())
                        && !permissionCodes.contains(pair.getPermissionCode())) {
                    pair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                    pair.setRevokedAt(now);
                    pair.setRevokedRevision(nextAccessRevision);
                    userScopePairRepository.save(pair);
                }
            }
            userScopePairRepository.flush();
        }
        LinkedHashSet<Long> affectedIds = new LinkedHashSet<>();
        for (AuthUser user : affectedUsers) {
            user.setAuthVersion(user.getAuthVersion() + 1);
            userRepository.save(user);
            affectedIds.add(user.getId());
        }
        userRepository.flush();
        auditService.record(actor, "ROLE_PERMISSIONS_REPLACED", "AUTH_ROLE", String.valueOf(saved.getId()), "SUCCESS",
                details("roleCode", saved.getCode(), "permissionCodes", permissionCodes,
                        "affectedUserCount", affectedIds.size(), "version", saved.getVersion()), httpRequest);
        sessionService.invalidateUsersAfterCommit(affectedIds);
        return toResponse(actor, saved);
    }

    private AuthRole lockRole(Long id) {
        if (id == null) {
            throw SecurityAdminException.badRequest("ROLE_ID_REQUIRED");
        }
        return roleRepository.findByIdForUpdate(id)
                .orElseThrow(() -> SecurityAdminException.notFound("ROLE_NOT_FOUND"));
    }

    private LinkedHashSet<AuthPermission> resolvePermissions(Collection<String> permissionCodes) {
        LinkedHashSet<AuthPermission> permissions = new LinkedHashSet<>();
        for (String code : permissionCodes) {
            AuthPermission permission = permissionRepository.findById(code)
                    .orElseThrow(() -> SecurityAdminException.badRequest("UNKNOWN_PERMISSION_CODE"));
            permissions.add(permission);
        }
        return permissions;
    }

    private String normalizeRoleCode(String raw) {
        if (raw == null) {
            throw SecurityAdminException.badRequest("ROLE_CODE_REQUIRED");
        }
        String code = raw.trim().toUpperCase(Locale.ROOT);
        if (!ROLE_CODE.matcher(code).matches()) {
            throw SecurityAdminException.badRequest("ROLE_CODE_INVALID");
        }
        return code;
    }

    private Set<String> normalizePermissionCodes(Collection<String> rawCodes, boolean required) {
        if (rawCodes == null || (required && rawCodes.isEmpty())) {
            throw SecurityAdminException.badRequest("PERMISSION_CODES_REQUIRED");
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String raw : rawCodes) {
            if (raw == null || raw.isBlank()) {
                throw SecurityAdminException.badRequest("PERMISSION_CODE_INVALID");
            }
            String code = raw.trim().toUpperCase(Locale.ROOT);
            if (!normalized.add(code)) {
                throw SecurityAdminException.badRequest("PERMISSION_CODES_DUPLICATE");
            }
            if (!PermissionCodes.isKnown(code)) {
                throw SecurityAdminException.badRequest("UNKNOWN_PERMISSION_CODE");
            }
        }
        return normalized;
    }

    private Set<String> normalizeSystemKeys(Collection<String> rawKeys) {
        if (rawKeys == null || rawKeys.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String raw : rawKeys) {
            if (raw == null || raw.isBlank()) {
                throw SecurityAdminException.badRequest("SYSTEM_KEY_INVALID");
            }
            String key = raw.trim();
            if (pairedAccessService != null && !pairedAccessService.isActiveRegisteredSystem(key)) {
                throw SecurityAdminException.badRequest("UNKNOWN_SYSTEM_KEY");
            }
            if (!normalized.add(key)) {
                throw SecurityAdminException.badRequest("SYSTEM_KEYS_DUPLICATE");
            }
        }
        return normalized;
    }

    private RoleResponse toResponse(CurrentUserPrincipal actor, AuthRole role) {
        long userCount = role.getId() == null ? 0 : userRepository.countByRoles_Id(role.getId());
        Set<String> viewerSystems = (actor != null && delegationGuard != null)
                ? delegationGuard.visibleAdminReadSystems(actor)
                : null;
        List<String> systemKeys = (role.getId() == null || roleSystemScopeRepository == null)
                ? List.of()
                : roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(role.getId()).stream()
                .map(ObsRoleSystemScope::getSystemKey)
                .filter(k -> viewerSystems == null || viewerSystems.contains(k))
                .toList();
        Long accessRev = accessRevisionService == null ? null : accessRevisionService.currentAccessRevision();
        Long templateId = null;
        String templateCode = null;
        Integer templatePriority = null;
        if (role.getId() != null && roleDashboardBindingRepository != null) {
            var bindingOpt = roleDashboardBindingRepository.findByRoleId(role.getId());
            if (bindingOpt.isPresent()) {
                templateId = bindingOpt.get().getTemplateId();
                templatePriority = bindingOpt.get().getPriority();
                if (dashboardTemplateRepository != null) {
                    templateCode = dashboardTemplateRepository.findById(templateId)
                            .map(ObsDashboardTemplate::getCode).orElse(null);
                }
            }
        }
        return RoleResponse.from(role, userCount, systemKeys, accessRev, templateId, templateCode, templatePriority);
    }

    private void checkVersion(long current, Long requested) {
        if (requested == null) {
            throw SecurityAdminException.badRequest("VERSION_REQUIRED");
        }
        if (current != requested) {
            throw SecurityAdminException.conflict("SECURITY_VERSION_CONFLICT",
                    Map.of("expectedVersion", current, "providedVersion", requested));
        }
    }

    private String requireName(String name) {
        if (name == null || name.isBlank() || name.trim().length() > 128) {
            throw SecurityAdminException.badRequest("ROLE_NAME_INVALID");
        }
        return name.trim();
    }

    private String normalizeDescription(String description) {
        if (description == null) {
            return null;
        }
        String normalized = description.trim();
        if (normalized.length() > 512) {
            throw SecurityAdminException.badRequest("ROLE_DESCRIPTION_INVALID");
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private static Map<String, Object> details(Object... values) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i + 1 < values.length; i += 2) {
            if (values[i] != null && values[i + 1] != null) {
                result.put(String.valueOf(values[i]), values[i + 1]);
            }
        }
        return result;
    }
}
