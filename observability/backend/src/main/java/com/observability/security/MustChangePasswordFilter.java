package com.observability.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Server-side gate for bootstrap/reset users before their first password change. */
public final class MustChangePasswordFilter extends OncePerRequestFilter {

    private final AccessDeniedHandler accessDeniedHandler;

    public MustChangePasswordFilter(AccessDeniedHandler accessDeniedHandler) {
        this.accessDeniedHandler = accessDeniedHandler;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        // Browser-public and machine-ingest POSTs are deliberately stateless
        // security domains.  A stale bootstrap Session must not turn an exact
        // anonymous/service boundary into a password-change response.
        if (PublicIngestGuardFilter.isPublicPost(request) || IngestTokenFilter.isMachinePost(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof CurrentUserPrincipal principal
                && principal.isMustChangePassword()
                && request.getRequestURI().startsWith(request.getContextPath() + "/api/v1/")
                && !isRecoveryEndpoint(request)) {
            accessDeniedHandler.handle(request, response,
                    new AccessDeniedException("password change required"));
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean isRecoveryEndpoint(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return "/api/v1/auth/me".equals(path)
                || "/api/v1/auth/change-password".equals(path)
                || "/api/v1/auth/logout".equals(path)
                || "/api/v1/auth/csrf".equals(path);
    }
}
