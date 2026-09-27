package com.observability.security;

import com.observability.model.AuthUser;
import com.observability.repository.AuthUserRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Transactional authentication state transitions and session invalidation. */
@Service
public class SecuritySessionService {

    public static final int MAX_FAILED_ATTEMPTS = 5;
    public static final long LOCK_MINUTES = 15;

    private final AuthUserRepository userRepository;
    private final SecurityAuditService auditService;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final SessionRegistry sessionRegistry;

    public SecuritySessionService(AuthUserRepository userRepository,
                                  SecurityAuditService auditService,
                                  PasswordEncoder passwordEncoder,
                                  SessionRegistry sessionRegistry) {
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = new PasswordPolicy();
        this.sessionRegistry = sessionRegistry;
    }

    @Transactional
    public CurrentUserPrincipal recordLoginSuccess(Authentication authentication, HttpServletRequest request) {
        CurrentUserPrincipal authenticated = authentication.getPrincipal() instanceof CurrentUserPrincipal principal
                ? principal : null;
        AuthUser user = authenticated == null
                ? userRepository.findByUsername(authentication.getName()).orElseThrow()
                : userRepository.findById(authenticated.getUserId()).orElseThrow();
        Instant now = Instant.now();
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(now);
        AuthUser saved = userRepository.saveAndFlush(user);
        auditService.record(CurrentUserPrincipal.from(saved), "LOGIN_SUCCESS", "AUTH_USER",
                String.valueOf(saved.getId()), "SUCCESS",
                Map.of("source", "form-login"), request);
        return CurrentUserPrincipal.from(saved);
    }

    /**
     * Records one failed authentication attempt.  The lock transition is audited
     * as its own action so 总体方案 §11's 登录成功/失败/锁定 are three distinguishable
     * events in the audit trail; the external response stays identical for every
     * branch, so this precision never leaks account state to the caller.
     */
    @Transactional
    public void recordLoginFailure(String username, HttpServletRequest request) {
        String normalized = normalizeForAudit(username);
        AuthUser user = normalized == null ? null : userRepository.findByUsername(normalized).orElse(null);
        Instant now = Instant.now();
        if (user == null) {
            auditService.record((Long) null, null, "LOGIN_FAILURE", "AUTH_USER", normalized, "DENIED",
                    Map.of("source", "form-login"), request);
            return;
        }
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
            auditService.record(CurrentUserPrincipal.from(user), "LOGIN_LOCKED", "AUTH_USER",
                    String.valueOf(user.getId()), "DENIED",
                    Map.of("source", "form-login", "status", "locked"), request);
            return;
        }
        if (user.getLockedUntil() != null && !user.getLockedUntil().isAfter(now)) {
            user.setLockedUntil(null);
            user.setFailedAttempts(0);
        }
        user.setFailedAttempts(user.getFailedAttempts() + 1);
        boolean justLocked = user.getFailedAttempts() >= MAX_FAILED_ATTEMPTS;
        if (justLocked) {
            user.setLockedUntil(now.plus(LOCK_MINUTES, ChronoUnit.MINUTES));
        }
        AuthUser saved = userRepository.saveAndFlush(user);
        auditService.record(CurrentUserPrincipal.from(saved),
                justLocked ? "LOGIN_LOCKED" : "LOGIN_FAILURE", "AUTH_USER",
                String.valueOf(saved.getId()), "DENIED",
                justLocked ? Map.of("source", "form-login", "status", "locked")
                        : Map.of("source", "form-login"), request);
    }

    /**
     * Changes a password in the same transaction as the security state and
     * audit event.  Sessions are expired only in the transaction's afterCommit
     * callback so a rollback cannot log a user out without changing the hash.
     */
    @Transactional
    public void changePassword(CurrentUserPrincipal principal, String oldPassword,
                               String newPassword, HttpServletRequest request) {
        AuthUser user = userRepository.findById(principal.getUserId()).orElseThrow();
        if (oldPassword == null || !passwordEncoder.matches(oldPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("old password is invalid");
        }
        passwordPolicy.validate(user.getUsername(), newPassword);
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("new password must differ");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        user.setPasswordChangedAt(Instant.now());
        user.setAuthVersion(user.getAuthVersion() + 1);
        AuthUser saved = userRepository.saveAndFlush(user);
        auditService.record(CurrentUserPrincipal.from(saved), "PASSWORD_CHANGED", "AUTH_USER",
                String.valueOf(saved.getId()), "SUCCESS",
                Map.of("source", "self-service", "authVersion", saved.getAuthVersion()), request);

        Runnable invalidate = () -> expireSessions(principal);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidate.run();
                }
            });
        } else {
            invalidate.run();
        }
    }

    /**
     * Register a post-commit invalidation for users whose effective security
     * state changed.  Registering before commit would create a dangerous
     * split-brain state when the database transaction subsequently rolls back.
     */
    public void invalidateUsersAfterCommit(Collection<Long> userIds) {
        Set<Long> ids = userIds == null ? Set.of() : new HashSet<>(userIds);
        if (ids.isEmpty()) {
            return;
        }
        Runnable invalidate = () -> expireUserIds(ids);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidate.run();
                }
            });
        } else {
            invalidate.run();
        }
    }

    public void invalidateUserAfterCommit(Long userId) {
        invalidateUsersAfterCommit(userId == null ? Set.of() : Set.of(userId));
    }

    private void expireSessions(CurrentUserPrincipal principal) {
        for (SessionInformation information : sessionRegistry.getAllSessions(principal, true)) {
            information.expireNow();
        }
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        if (current != null && current.getPrincipal() instanceof CurrentUserPrincipal currentPrincipal
                && currentPrincipal.equals(principal)) {
            for (SessionInformation information : sessionRegistry.getAllSessions(currentPrincipal, true)) {
                information.expireNow();
            }
        }
    }

    private void expireUserIds(Set<Long> userIds) {
        for (Object candidate : sessionRegistry.getAllPrincipals()) {
            if (!(candidate instanceof CurrentUserPrincipal principal)
                    || principal.getUserId() == null || !userIds.contains(principal.getUserId())) {
                continue;
            }
            for (SessionInformation information : sessionRegistry.getAllSessions(principal, true)) {
                information.expireNow();
            }
        }
    }

    private String normalizeForAudit(String username) {
        if (username == null) {
            return null;
        }
        try {
            return passwordPolicy.normalizeUsername(username);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
