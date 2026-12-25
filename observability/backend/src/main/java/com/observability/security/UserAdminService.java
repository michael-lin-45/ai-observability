package com.observability.security;

import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserScopePair;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.security.dto.PageResponse;
import com.observability.security.dto.PasswordResetRequest;
import com.observability.security.dto.UserAdminResponse;
import com.observability.security.dto.UserCreateRequest;
import com.observability.security.dto.UserPatchRequest;
import com.observability.security.dto.UserRolesRequest;
import com.observability.security.dto.UserUnlockRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Transactional user lifecycle and role assignment operations. */
@Service
public class UserAdminService {

    private static final String SUPER_ADMIN = "SUPER_ADMIN";

    private final AuthUserRepository userRepository;
    private final AuthRoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final SecurityAuditService auditService;
    private final SecuritySessionService sessionService;
    private UserScopePairRepository userScopePairRepository;
    private AccessRevisionService accessRevisionService;
    private AccessDelegationGuard delegationGuard;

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

    public UserAdminService(AuthUserRepository userRepository,
                            AuthRoleRepository roleRepository,
                            PasswordEncoder passwordEncoder,
                            SecurityAuditService auditService,
                            SecuritySessionService sessionService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = new PasswordPolicy();
        this.auditService = auditService;
        this.sessionService = sessionService;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserAdminResponse> listUsers(int page, int size, String username, Boolean enabled) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 200);
        PageRequest request = PageRequest.of(safePage, safeSize,
                Sort.by(Sort.Order.asc("username"), Sort.Order.asc("id")));
        String normalized = username == null ? null : username.trim().toLowerCase(Locale.ROOT);
        Page<AuthUser> result;
        if (enabled != null && normalized != null && !normalized.isBlank()) {
            result = userRepository.findByUsernameContainingIgnoreCaseAndEnabled(normalized, enabled, request);
        } else if (enabled != null) {
            result = userRepository.findByEnabled(enabled, request);
        } else if (normalized != null && !normalized.isBlank()) {
            result = userRepository.findByUsernameContainingIgnoreCase(normalized, request);
        } else {
            result = userRepository.findAll(request);
        }
        List<UserAdminResponse> content = result.getContent().stream().map(UserAdminResponse::from).toList();
        return new PageResponse<>(content, result.getNumber(), result.getSize(), result.getTotalElements(),
                result.getTotalPages(), "username:asc,id:asc");
    }

    @Transactional
    public UserAdminResponse createUser(CurrentUserPrincipal actor, UserCreateRequest request,
                                        HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("USER_REQUEST_REQUIRED");
        }
        String username = normalizeUsername(request.username());
        String rawPassword = validatePassword(username, request.password());
        String displayName = normalizeDisplayName(request.displayName(), username);
        if (userRepository.existsByUsername(username)) {
            throw SecurityAdminException.conflict("USERNAME_ALREADY_EXISTS");
        }
        Set<String> roleCodes = normalizeCodes(request.roles(), "ROLE_CODES", true);
        LinkedHashSet<AuthRole> roles = resolveRoles(roleCodes);
        if (delegationGuard != null) {
            delegationGuard.assertCanAssignRoles(actor, null, roles, httpRequest);
        }
        Instant now = Instant.now();
        AuthUser user = AuthUser.builder()
                .username(username)
                .displayName(displayName)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .enabled(true)
                .mustChangePassword(true)
                .failedAttempts(0)
                .passwordChangedAt(now)
                .authVersion(0)
                .createdAt(now)
                .updatedAt(now)
                .roles(roles)
                .build();
        try {
            AuthUser saved = userRepository.saveAndFlush(user);
            auditService.record(actor, "USER_CREATED", "AUTH_USER", String.valueOf(saved.getId()), "SUCCESS",
                    details("roleCodes", roleCodes, "mustChangePassword", true), httpRequest);
            return UserAdminResponse.from(saved);
        } catch (DataIntegrityViolationException exception) {
            throw SecurityAdminException.conflict("USERNAME_ALREADY_EXISTS");
        }
    }

    @Transactional
    public UserAdminResponse updateUser(CurrentUserPrincipal actor, Long id, UserPatchRequest request,
                                        HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("USER_REQUEST_REQUIRED");
        }
        return updateUser(actor, id, request.displayName(), request.enabled(), request.version(), httpRequest);
    }

    @Transactional
    public UserAdminResponse updateUser(CurrentUserPrincipal actor, Long id, String displayName,
                                        Boolean enabled, Long version, HttpServletRequest httpRequest) {
        if (displayName == null && enabled == null) {
            throw SecurityAdminException.badRequest("USER_UPDATE_EMPTY");
        }
        // All operations which can disable an administrator acquire the same
        // SUPER_ADMIN lock set before the target row.  This deterministic
        // order prevents two cross-disable requests from deadlocking while
        // still making the last-admin check transactionally authoritative.
        if (enabled != null && !enabled) {
            lockEnabledSuperAdmins();
        }
        AuthUser user = lockUser(id);
        if (delegationGuard != null) {
            delegationGuard.assertCanManageTargetUser(actor, user, httpRequest);
        }
        checkVersion(user.getVersion(), version);
        boolean enabledChanged = enabled != null && enabled != user.isEnabled();
        if (enabled != null && !enabled && sameActor(actor, user)) {
            throw SecurityAdminException.conflict("SELF_DISABLE_FORBIDDEN");
        }
        if (enabledChanged && !enabled && hasRole(user, SUPER_ADMIN)) {
            assertNotLastSuperAdmin();
        }
        if (displayName != null) {
            user.setDisplayName(normalizeDisplayName(displayName, user.getUsername()));
        }
        if (enabledChanged) {
            user.setEnabled(enabled);
            user.setAuthVersion(user.getAuthVersion() + 1);
            if (accessRevisionService != null) {
                accessRevisionService.bumpAccessRevision(actor == null ? "system" : actor.getUsername());
            }
        }
        AuthUser saved = userRepository.saveAndFlush(user);
        Map<String, Object> details = details("enabled", saved.isEnabled(),
                "changed", enabledChanged, "version", saved.getVersion());
        auditService.record(actor, enabledChanged ? "USER_STATUS_CHANGED" : "USER_UPDATED", "AUTH_USER",
                String.valueOf(saved.getId()), "SUCCESS", details, httpRequest);
        if (enabledChanged) {
            sessionService.invalidateUserAfterCommit(saved.getId());
        }
        return UserAdminResponse.from(saved);
    }

    @Transactional
    public UserAdminResponse replaceRoles(CurrentUserPrincipal actor, Long id, UserRolesRequest request,
                                           HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("ROLE_REQUEST_REQUIRED");
        }
        return replaceRoles(actor, id, request.roleCodes(), request.version(), httpRequest);
    }

    @Transactional
    public UserAdminResponse replaceRoles(CurrentUserPrincipal actor, Long id, Collection<String> rawRoleCodes,
                                          Long version, HttpServletRequest httpRequest) {
        lockEnabledSuperAdmins();
        AuthUser user = lockUser(id);
        if (delegationGuard != null) {
            delegationGuard.assertCanManageTargetUser(actor, user, httpRequest);
        }
        checkVersion(user.getVersion(), version);
        Set<String> roleCodes = normalizeCodes(rawRoleCodes, "ROLE_CODES", true);
        LinkedHashSet<AuthRole> roles = resolveRoles(roleCodes);
        if (delegationGuard != null) {
            delegationGuard.assertCanAssignRoles(actor, user, roles, httpRequest);
        }
        if (sameActor(actor, user) && !hasAdministrativePermissions(roles)) {
            throw SecurityAdminException.conflict("SELF_ADMIN_ACCESS_REMOVAL_FORBIDDEN");
        }
        boolean hadSuperAdmin = hasRole(user, SUPER_ADMIN);
        boolean willHaveSuperAdmin = roles.stream().anyMatch(role -> SUPER_ADMIN.equals(role.getCode()));
        if (hadSuperAdmin && !willHaveSuperAdmin && user.isEnabled()) {
            assertNotLastSuperAdmin();
        }
        Set<Long> affected = Set.of(user.getId());
        if (roleCodesEqual(user.getRoles(), roles)) {
            return UserAdminResponse.from(user);
        }
        Set<Long> previousRoleIds = user.getRoles() == null ? Set.of() : user.getRoles().stream()
                .map(AuthRole::getId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        Set<Long> nextRoleIds = roles.stream()
                .map(AuthRole::getId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        user.setRoles(roles);
        user.setAuthVersion(user.getAuthVersion() + 1);
        AuthUser saved = userRepository.saveAndFlush(user);
        long nextAccessRevision = accessRevisionService == null ? 0L
                : accessRevisionService.bumpAccessRevision(actor == null ? "system" : actor.getUsername());
        if (userScopePairRepository != null) {
            Instant now = Instant.now();
            for (Long removedRoleId : previousRoleIds) {
                if (!nextRoleIds.contains(removedRoleId)) {
                    List<ObsUserScopePair> activeLegacy = userScopePairRepository
                            .findByUserIdAndSourceRoleIdAndStatus(saved.getId(), removedRoleId, ObsUserScopePair.STATUS_ACTIVE);
                    for (ObsUserScopePair pair : activeLegacy) {
                        if (ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())) {
                            pair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                            pair.setRevokedAt(now);
                            pair.setRevokedRevision(nextAccessRevision);
                            userScopePairRepository.save(pair);
                        }
                    }
                }
            }
            userScopePairRepository.flush();
        }
        // 用户名不进 details：白名单里没有 username 键，传了也只是静默丢弃。
        // 需要回溯是谁的行时用 targetId（审计已记 user id），别再造一个假字段。
        auditService.record(actor, "USER_ROLES_REPLACED", "AUTH_USER", String.valueOf(saved.getId()), "SUCCESS",
                details("roleCodes", roleCodes,
                        "authVersion", saved.getAuthVersion(), "version", saved.getVersion()), httpRequest);
        sessionService.invalidateUsersAfterCommit(affected);
        return UserAdminResponse.from(saved);
    }

    @Transactional
    public UserAdminResponse resetPassword(CurrentUserPrincipal actor, Long id, PasswordResetRequest request,
                                           HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("PASSWORD_RESET_REQUEST_REQUIRED");
        }
        AuthUser user = lockUser(id);
        if (delegationGuard != null) {
            delegationGuard.assertCanManageTargetUser(actor, user, httpRequest);
        }
        checkVersion(user.getVersion(), request.version());
        if (sameActor(actor, user)) {
            throw SecurityAdminException.conflict("SELF_PASSWORD_RESET_FORBIDDEN");
        }
        String rawPassword = validatePassword(user.getUsername(), request.temporaryPassword());
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setMustChangePassword(true);
        user.setPasswordChangedAt(Instant.now());
        user.setAuthVersion(user.getAuthVersion() + 1);
        AuthUser saved = userRepository.saveAndFlush(user);
        auditService.record(actor, "USER_PASSWORD_RESET", "AUTH_USER", String.valueOf(saved.getId()), "SUCCESS",
                details("mustChangePassword", true,
                        "authVersion", saved.getAuthVersion(), "version", saved.getVersion()), httpRequest);
        sessionService.invalidateUserAfterCommit(saved.getId());
        return UserAdminResponse.from(saved);
    }

    @Transactional
    public UserAdminResponse unlockUser(CurrentUserPrincipal actor, Long id, UserUnlockRequest request,
                                        HttpServletRequest httpRequest) {
        if (request == null) {
            throw SecurityAdminException.badRequest("UNLOCK_REQUEST_REQUIRED");
        }
        AuthUser user = lockUser(id);
        if (delegationGuard != null) {
            delegationGuard.assertCanManageTargetUser(actor, user, httpRequest);
        }
        checkVersion(user.getVersion(), request.version());
        boolean changed = user.getFailedAttempts() != 0 || user.getLockedUntil() != null;
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        if (changed) {
            user.setAuthVersion(user.getAuthVersion() + 1);
        }
        AuthUser saved = userRepository.saveAndFlush(user);
        auditService.record(actor, "USER_UNLOCKED", "AUTH_USER", String.valueOf(saved.getId()), "SUCCESS",
                details("changed", changed,
                        "authVersion", saved.getAuthVersion(), "version", saved.getVersion()), httpRequest);
        if (changed) {
            sessionService.invalidateUserAfterCommit(saved.getId());
        }
        return UserAdminResponse.from(saved);
    }

    private AuthUser lockUser(Long id) {
        if (id == null) {
            throw SecurityAdminException.badRequest("USER_ID_REQUIRED");
        }
        return userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> SecurityAdminException.notFound("USER_NOT_FOUND"));
    }

    private LinkedHashSet<AuthRole> resolveRoles(Collection<String> roleCodes) {
        LinkedHashSet<AuthRole> roles = new LinkedHashSet<>();
        for (String code : roleCodes) {
            AuthRole role = roleRepository.findByCode(code)
                    .orElseThrow(() -> SecurityAdminException.badRequest("UNKNOWN_ROLE_CODE"));
            roles.add(role);
        }
        return roles;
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

    private void assertNotLastSuperAdmin() {
        long count = userRepository.countEnabledUsersByRoleCode(SUPER_ADMIN);
        if (count <= 1) {
            throw SecurityAdminException.conflict("LAST_SUPER_ADMIN_REQUIRED");
        }
    }

    private void lockEnabledSuperAdmins() {
        try {
            userRepository.findEnabledUsersByRoleCodeForUpdate(SUPER_ADMIN);
        } catch (ObjectOptimisticLockingFailureException exception) {
            // Hibernate's follow-on pessimistic lock can observe a row version
            // changed while waiting.  Surface the same business conflict as a
            // stale admin mutation instead of leaking a persistence exception.
            throw SecurityAdminException.conflict("SECURITY_VERSION_CONFLICT");
        }
    }

    private String normalizeUsername(String username) {
        try {
            return passwordPolicy.normalizeUsername(username);
        } catch (IllegalArgumentException exception) {
            throw SecurityAdminException.badRequest("USERNAME_INVALID");
        }
    }

    private String validatePassword(String username, String rawPassword) {
        try {
            return passwordPolicy.validate(username, rawPassword);
        } catch (IllegalArgumentException exception) {
            throw SecurityAdminException.badRequest("PASSWORD_POLICY_INVALID");
        }
    }

    private boolean sameActor(CurrentUserPrincipal actor, AuthUser target) {
        return actor != null && actor.getUserId() != null && actor.getUserId().equals(target.getId());
    }

    private static boolean hasRole(AuthUser user, String code) {
        return user.getRoles() != null && user.getRoles().stream().anyMatch(role -> code.equals(role.getCode()));
    }

    private static boolean hasAdministrativePermissions(Collection<AuthRole> roles) {
        Set<String> permissions = new HashSet<>();
        for (AuthRole role : roles) {
            if (role.getPermissions() != null) {
                role.getPermissions().forEach(permission -> permissions.add(permission.getCode()));
            }
        }
        return permissions.contains(PermissionCodes.OBS_USER_WRITE)
                && permissions.contains(PermissionCodes.OBS_ROLE_WRITE);
    }

    private static boolean roleCodesEqual(Collection<AuthRole> current, Collection<AuthRole> next) {
        Set<String> left = current == null ? Set.of() : current.stream().map(AuthRole::getCode).collect(java.util.stream.Collectors.toSet());
        Set<String> right = next == null ? Set.of() : next.stream().map(AuthRole::getCode).collect(java.util.stream.Collectors.toSet());
        return left.equals(right);
    }

    private Set<String> normalizeCodes(Collection<String> rawCodes, String field, boolean required) {
        if (rawCodes == null || (required && rawCodes.isEmpty())) {
            throw SecurityAdminException.badRequest(field + "_REQUIRED");
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String raw : rawCodes) {
            if (raw == null || raw.isBlank()) {
                throw SecurityAdminException.badRequest(field + "_INVALID");
            }
            String code = raw.trim().toUpperCase(Locale.ROOT);
            if (!normalized.add(code)) {
                throw SecurityAdminException.badRequest(field + "_DUPLICATE");
            }
        }
        return normalized;
    }

    private String normalizeDisplayName(String displayName, String fallback) {
        String normalized = displayName == null ? fallback : displayName.trim();
        if (normalized == null || normalized.isBlank() || normalized.length() > 128) {
            throw SecurityAdminException.badRequest("DISPLAY_NAME_INVALID");
        }
        return normalized;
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
