package com.observability.security;

import com.observability.model.AuthUser;
import com.observability.repository.AuthUserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Re-checks the persisted user version on every request made by a human
 * principal.  Public and machine requests have different principal types and
 * therefore do not enter this check.
 */
public final class AuthVersionFilter extends OncePerRequestFilter {

    private final AuthUserRepository userRepository;
    private final SessionRegistry sessionRegistry;
    private final JsonSecurityResponseWriter responseWriter;

    public AuthVersionFilter(AuthUserRepository userRepository,
                             SessionRegistry sessionRegistry,
                             JsonSecurityResponseWriter responseWriter) {
        this.userRepository = userRepository;
        this.sessionRegistry = sessionRegistry;
        this.responseWriter = responseWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (IngestTokenFilter.isMachinePost(request) || PublicIngestGuardFilter.isPublicPost(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication != null && authentication.getPrincipal() instanceof CurrentUserPrincipal principal)) {
            filterChain.doFilter(request, response);
            return;
        }

        AuthUser user;
        try {
            user = userRepository.findById(principal.getUserId()).orElse(null);
        } catch (RuntimeException ignored) {
            invalidate(request, principal);
            responseWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, 401001, "AUTH_REQUIRED");
            return;
        }
        if (user == null || !user.isEnabled() || user.getAuthVersion() != principal.getAuthVersion()) {
            invalidate(request, principal);
            if (SessionCookieSupport.hasSessionCookie(request)) {
                SessionCookieSupport.clearSessionCookie(response);
            }
            responseWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, 401001, "AUTH_REQUIRED");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private void invalidate(HttpServletRequest request, CurrentUserPrincipal principal) {
        for (SessionInformation information : sessionRegistry.getAllSessions(principal, true)) {
            information.expireNow();
        }
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // The session may already have been expired by concurrency control.
            }
        }
    }
}
