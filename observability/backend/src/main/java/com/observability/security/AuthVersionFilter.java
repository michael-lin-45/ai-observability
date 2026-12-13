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
        // 2026-12-14 修复（改密后登录页永久锁死）：改密 bump authVersion 后，浏览器残留的
        // 旧 OBSSESSION 会让 /api/v1/auth/csrf 与 POST /api/v1/auth/login 一并 401 —— 登录页
        // 拿不到 CSRF，登录请求进不了认证层（审计表零记录），用户只看到"用户名或密码错误"，
        // 且浏览器不会主动丢弃该 Cookie。对**匿名入口**的处理改为：
        //   - 会话健康 → 原样放行（不得误伤登录态用户的 /csrf）；
        //   - 会话真过期（用户不存在/停用/版本不匹配）→ 作废 + 清 Cookie，**继续放行**，
        //     让用户能重新拿到 CSRF 并登录；其余受保护路径仍按原逻辑 401。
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
            if (isAnonymousEntry(request)) {
                filterChain.doFilter(request, response);
                return;
            }
            responseWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, 401001, "AUTH_REQUIRED");
            return;
        }
        filterChain.doFilter(request, response);
    }

    /** 匿名入口：无需会话即可访问，旧会话不得把它们打成 401。 */
    private static boolean isAnonymousEntry(HttpServletRequest request) {
        String path = request.getRequestURI();
        String method = request.getMethod();
        if ("GET".equals(method)) {
            return "/api/v1/auth/csrf".equals(path) || "/health".equals(path);
        }
        if ("POST".equals(method)) {
            return "/api/v1/auth/login".equals(path)
                    || "/api/v1/public/business-events".equals(path)
                    || "/api/v1/public/answer-feedback".equals(path);
        }
        return false;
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
