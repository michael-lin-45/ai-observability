package com.observability.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

import java.io.IOException;

/** Records failure/lockout state; 2026-12-13 起锁定与密码错对外响应分离（主人产品决定）。 */
public final class JsonAuthenticationFailureHandler implements AuthenticationFailureHandler {

    /** 401003：账号处于锁定窗口（含第 5 次错密刚刚触发锁定的那一次）。 */
    public static final int CODE_ACCOUNT_LOCKED = 401003;
    public static final String REASON_ACCOUNT_LOCKED = "ACCOUNT_LOCKED";

    private final SecuritySessionService sessionService;
    private final JsonSecurityResponseWriter writer;

    public JsonAuthenticationFailureHandler(SecuritySessionService sessionService,
                                            JsonSecurityResponseWriter writer) {
        this.sessionService = sessionService;
        this.writer = writer;
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException exception) throws IOException, ServletException {
        SecuritySessionService.LoginFailureKind kind =
                sessionService.recordLoginFailure(request.getParameter("username"), request);
        // LockedException = 锁定期密码正确（pre-auth check 先于密码校验抛出），同样按锁定提示。
        if (kind == SecuritySessionService.LoginFailureKind.ACCOUNT_LOCKED
                || exception instanceof org.springframework.security.authentication.LockedException) {
            writer.write(response, HttpServletResponse.SC_UNAUTHORIZED, CODE_ACCOUNT_LOCKED, REASON_ACCOUNT_LOCKED);
            return;
        }
        writer.write(response, HttpServletResponse.SC_UNAUTHORIZED, 401002, "AUTHENTICATION_FAILED");
    }
}
