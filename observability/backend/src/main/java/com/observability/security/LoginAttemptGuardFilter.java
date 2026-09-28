package com.observability.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Per-client budget for login attempts on the interactive port.
 *
 * <p>The account lockout in {@link SecuritySessionService} protects one account at a time and is
 * itself abusable (five wrong passwords deny a known administrator for 15 minutes). This filter is
 * the other half: it bounds how many attempts a single client may make across all accounts. The
 * bucket key is the edge-provided client address — see
 * {@link ClientIdentityResolver#resolveLoginIdentity(HttpServletRequest)} for why that is neither
 * the socket peer alone nor {@code X-Forwarded-For}. nginx's {@code zone=obs_login} remains the
 * coarse first line; see 详细设计 §10 and the release checklist.
 */
public final class LoginAttemptGuardFilter extends OncePerRequestFilter {

    public static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final RequestMatcher LOGIN_POST = new AntPathRequestMatcher(LOGIN_PATH, "POST");

    private final PublicIngestRateLimiter limiter;
    private final ClientIdentityResolver clientIdentity;
    private final JsonSecurityResponseWriter responseWriter;

    public LoginAttemptGuardFilter(PublicIngestRateLimiter limiter,
                                   ClientIdentityResolver clientIdentity,
                                   JsonSecurityResponseWriter responseWriter) {
        this.limiter = limiter;
        this.clientIdentity = clientIdentity;
        this.responseWriter = responseWriter;
    }

    static boolean isLoginAttempt(HttpServletRequest request) {
        return LOGIN_POST.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!isLoginAttempt(request) || limiter.allow(clientIdentity.resolveLoginIdentity(request))) {
            filterChain.doFilter(request, response);
            return;
        }
        // Deliberately the same generic body as any other rate rejection: no hint about which
        // accounts exist, and no countdown an attacker can probe for.
        responseWriter.write(response, 429, 429001, "RATE_LIMITED");
    }
}
