package com.observability.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;

/** Enforces the configured idle timeout before a stale session can load security state. */
public final class SessionTimeoutFilter extends OncePerRequestFilter {

    private final Duration timeout;
    private final AuthenticationEntryPoint authenticationEntryPoint;

    public SessionTimeoutFilter(Duration timeout, AuthenticationEntryPoint authenticationEntryPoint) {
        this.timeout = timeout;
        this.authenticationEntryPoint = authenticationEntryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (PublicIngestGuardFilter.isPublicPost(request) || IngestTokenFilter.isMachinePost(request)) {
            // Do not load or validate a human OBSSESSION in these exact
            // domains.  Besides avoiding idle-timeout rejection, masking the
            // requested session id prevents Spring's global invalid-session
            // strategy from turning a public/service request into a 401.
            filterChain.doFilter(new StatelessDomainRequest(request), response);
            return;
        }
        HttpSession session = request.getSession(false);
        if (session != null && isExpired(session)) {
            SecurityContextHolder.clearContext();
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // The servlet container may have expired it concurrently.
            }
            authenticationEntryPoint.commence(request, response,
                    new org.springframework.security.authentication.CredentialsExpiredException(
                            "session expired"));
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean isExpired(HttpSession session) {
        long timeoutMillis = timeout.toMillis();
        if (timeoutMillis <= 0) {
            return false;
        }
        long idleMillis = System.currentTimeMillis() - session.getLastAccessedTime();
        return idleMillis >= timeoutMillis;
    }

    private static final class StatelessDomainRequest extends HttpServletRequestWrapper {

        private StatelessDomainRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public HttpSession getSession() {
            return null;
        }

        @Override
        public HttpSession getSession(boolean create) {
            return null;
        }

        @Override
        public String getRequestedSessionId() {
            return null;
        }

        @Override
        public boolean isRequestedSessionIdValid() {
            return false;
        }

        @Override
        public boolean isRequestedSessionIdFromCookie() {
            return false;
        }

        @Override
        public boolean isRequestedSessionIdFromURL() {
            return false;
        }

        @Override
        public Cookie[] getCookies() {
            Cookie[] cookies = super.getCookies();
            if (cookies == null) {
                return null;
            }
            Cookie[] retained = Arrays.stream(cookies)
                    .filter(cookie -> !"OBSSESSION".equals(cookie.getName()))
                    .toArray(Cookie[]::new);
            return retained.length == 0 ? null : retained;
        }
    }
}
