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
        // 先投影再写：bulk update 会清空持久化上下文，投影依赖的角色集合要在读到的这一刻取。
        CurrentUserPrincipal projection = CurrentUserPrincipal.from(user);
        userRepository.recordSuccessfulLogin(user.getId(), Instant.now());
        auditService.record(projection, "LOGIN_SUCCESS", "AUTH_USER",
                String.valueOf(user.getId()), "SUCCESS",
                Map.of("source", "form-login"), request);
        return projection;
    }

    /**
     * Records one failed authentication attempt.  The lock transition is audited
     * as its own action so 总体方案 §11's 登录成功/失败/锁定 are three distinguishable
     * events in the audit trail.
     *
     * <p>2026-12-13 主人产品决定：锁定不再与密码错共用同一外部响应（原设计为反探测
     * 统一文案，见 B3 验收口径）。登录失败现在区分返回：
     * {@link LoginFailureKind#ACCOUNT_LOCKED}（含第 5 次错密触发刚刚锁定的那一次）
     * 会让失败处理器回 401003/ACCOUNT_LOCKED，其余仍为 401002/AUTHENTICATION_FAILED。
     * 账号存在性依旧不泄漏：未知用户与已知用户错密外部响应一致。</p>
     */
    public enum LoginFailureKind { UNKNOWN_USER, BAD_CREDENTIALS, ACCOUNT_LOCKED }

    @Transactional
    public LoginFailureKind recordLoginFailure(String username, HttpServletRequest request) {
        String normalized = normalizeForAudit(username);
        AuthUser user = normalized == null ? null : userRepository.findByUsername(normalized).orElse(null);
        Instant now = Instant.now();
        if (user == null) {
            auditService.record((Long) null, null, "LOGIN_FAILURE", "AUTH_USER", normalized, "DENIED",
                    Map.of("source", "form-login"), request);
            return LoginFailureKind.UNKNOWN_USER;
        }
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now)) {
            auditService.record(CurrentUserPrincipal.from(user), "LOGIN_LOCKED", "AUTH_USER",
                    String.valueOf(user.getId()), "DENIED",
                    Map.of("source", "form-login", "status", "locked"), request);
            return LoginFailureKind.ACCOUNT_LOCKED;
        }
        // 计数交给 SQL：并发撞在同一账号上时，实体写会抛乐观锁异常并把 401 变成 500，
        // 而 bulk 更新既不会丢计数，也不会动管理台读到的 version（AUTH-D-067）。
        userRepository.clearExpiredLock(user.getId(), now);
        userRepository.recordFailedAttempt(user.getId(), MAX_FAILED_ATTEMPTS,
                now.plus(LOCK_MINUTES, ChronoUnit.MINUTES), now);
        AuthUser after = userRepository.findById(user.getId()).orElseThrow();
        boolean justLocked = after.getLockedUntil() != null;
        auditService.record(CurrentUserPrincipal.from(after),
                justLocked ? "LOGIN_LOCKED" : "LOGIN_FAILURE", "AUTH_USER",
                String.valueOf(after.getId()), "DENIED",
                justLocked ? Map.of("source", "form-login", "status", "locked")
                        : Map.of("source", "form-login"), request);
        return justLocked ? LoginFailureKind.ACCOUNT_LOCKED : LoginFailureKind.BAD_CREDENTIALS;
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
            // 2026-12-14 修复：只 expireNow 会把会话留在"已过期"状态，ConcurrentSessionFilter
            // 随后对**匿名入口**（GET /api/v1/auth/csrf、POST /api/v1/auth/login）也回 401 并清
            // Cookie —— 登录页拿不到 CSRF、登录 POST 根本不发，用户只看到"用户名或密码错误"。
            // 从注册表移除后，该会话 ID 变成"未知会话"直接按匿名处理，改由 AuthVersionFilter
            // 按版本差拦截受保护接口（匿名入口已放行），强制重登的安全属性不变。
            sessionRegistry.removeSessionInformation(information.getSessionId());
        }
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        if (current != null && current.getPrincipal() instanceof CurrentUserPrincipal currentPrincipal
                && currentPrincipal.equals(principal)) {
            for (SessionInformation information : sessionRegistry.getAllSessions(currentPrincipal, true)) {
                information.expireNow();
                sessionRegistry.removeSessionInformation(information.getSessionId());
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
                // 与 expireSessions 同因（2026-12-14）：管理员重置密码 / 停用账号走这条路径，
                // 只标记过期会让 ConcurrentSessionFilter 把匿名入口（/csrf、/login）也 401，
                // 登录页永久拿不到 CSRF。移除注册表条目 → 该会话退化为匿名，由 AuthVersionFilter 兜底。
                sessionRegistry.removeSessionInformation(information.getSessionId());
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
