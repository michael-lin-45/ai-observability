package com.observability.process;

import com.observability.repository.AuthUserRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import java.time.Clock;
import java.time.Duration;

/** Live grant lookup for one server-bound window. Does not install an endpoint or grant a permission. */
final class RawReasoningSessionAccess {
    static final String RAW_READ = "OBS_TRACE_RAW_TEST_READ";
    private static final RawReasoningWindow.Grants DENIED = new RawReasoningWindow.Grants(false, false);

    private final AuthUserRepository users;
    private final SystemScopeService scopes;
    private final SessionRegistry sessions;
    private final Clock clock;

    RawReasoningSessionAccess(AuthUserRepository users, SystemScopeService scopes,
                              SessionRegistry sessions, Clock clock) {
        this.users = users;
        this.scopes = scopes;
        this.sessions = sessions;
        this.clock = clock;
    }

    RawReasoningWindow.GrantLookup bind(CurrentUserPrincipal operator, HttpSession session) {
        long userId = operator.getUserId();
        long authVersion = operator.getAuthVersion();
        String sessionId = session.getId();
        return binding -> {
            if (!Long.toString(userId).equals(binding.operator()) || !sessionId.equals(binding.session())
                    || !sessionIsLive(session, sessionId, userId, authVersion)) {
                return DENIED;
            }
            var user = users.findById(userId).orElse(null);
            if (user == null || !user.isEnabled() || user.isMustChangePassword()
                    || user.getAuthVersion() != authVersion
                    || (user.getLockedUntil() != null && user.getLockedUntil().isAfter(clock.instant()))) {
                return DENIED;
            }
            var live = CurrentUserPrincipal.from(user).getPermissionCodes();
            var result = new RawReasoningWindow.Grants(live.contains(RAW_READ),
                    live.contains(PermissionCodes.OBS_TRACE_READ)
                            && scopes.visibleSystemKeys(user, PermissionCodes.OBS_TRACE_READ).contains(binding.system()));
            return sessionIsLive(session, sessionId, userId, authVersion) ? result : DENIED;
        };
    }

    /** Necessary human approval-creation gate only: never mints a window or authenticates a source DTO. */
    java.util.function.BooleanSupplier bindApproval(CurrentUserPrincipal operator, HttpSession session,
            String approvedSystem, long approvedAuthVersion, String approvedSessionId) {
        if (operator == null || session == null || approvedSystem == null || approvedSystem.isBlank()
                || !approvedSystem.matches("[A-Za-z0-9._-]{1,128}") || approvedSessionId == null
                || operator.getAuthVersion() != approvedAuthVersion || !approvedSessionId.equals(session.getId())) {
            return () -> false;
        }
        long userId = operator.getUserId();
        return () -> {
            try {
                if (!sessionIsLive(session, approvedSessionId, userId, approvedAuthVersion)) return false;
                var user = users.findById(userId).orElse(null);
                if (user == null || !user.isEnabled() || user.isMustChangePassword()
                        || user.getAuthVersion() != approvedAuthVersion
                        || (user.getLockedUntil() != null && user.getLockedUntil().isAfter(clock.instant()))) return false;
                var permissions = CurrentUserPrincipal.from(user).getPermissionCodes();
                boolean allowed = permissions.contains(RAW_READ)
                        && permissions.contains("OBS_TRACE_RAW_TEST_MANAGE")
                        && permissions.contains(PermissionCodes.OBS_TRACE_READ)
                        && scopes.visibleSystemKeys(user, PermissionCodes.OBS_TRACE_READ).contains(approvedSystem);
                return allowed && sessionIsLive(session, approvedSessionId, userId, approvedAuthVersion);
            } catch (RuntimeException staleOrUnavailable) { return false; }
        };
    }

    private boolean sessionIsLive(HttpSession session, String sessionId, long userId, long authVersion) {
        var registered = sessions.getSessionInformation(sessionId);
        if (registered == null || registered.isExpired() || !sessionId.equals(session.getId())) {
            return false;
        }
        int idleSeconds = session.getMaxInactiveInterval();
        if (idleSeconds > 0 && clock.millis() - session.getLastAccessedTime()
                >= Duration.ofSeconds(idleSeconds).toMillis()) {
            return false;
        }
        Object context = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        if (!(context instanceof SecurityContext security) || security.getAuthentication() == null
                || !security.getAuthentication().isAuthenticated()) {
            return false;
        }
        return security.getAuthentication().getPrincipal() instanceof CurrentUserPrincipal principal
                && principal.getUserId() == userId && principal.getAuthVersion() == authVersion;
    }
}
