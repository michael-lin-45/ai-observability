package com.observability.security;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/** Cookie helpers for the browser session boundary. */
public final class SessionCookieSupport {

    /**
     * 与 {@code server.servlet.session.cookie.secure} 一致。删除指令必须带上下发时同样的属性，
     * 否则在 HTTPS 站点上会试图用一个非 Secure 的 Set-Cookie 去覆盖 Secure 会话 Cookie。
     * 由 SecurityConfig 在启动时写入一次；运行期不再变化。
     */
    private static volatile boolean sessionCookieSecure;

    private SessionCookieSupport() {
    }

    static void configure(boolean secure) {
        sessionCookieSecure = secure;
    }

    /**
     * Remove the server session cookie when a client presents an expired or
     * invalid session.  The cookie is HttpOnly, so the browser cannot repair
     * the stale value from JavaScript before the next login attempt.
     */
    public static void clearSessionCookie(HttpServletResponse response) {
        String cookie = "OBSSESSION=; Max-Age=0; Path=/; HttpOnly; SameSite=Lax"
                + (sessionCookieSecure ? "; Secure" : "");
        response.addHeader("Set-Cookie", cookie);
    }

    public static boolean hasSessionCookie(HttpServletRequest request) {
        if (request.getCookies() == null) {
            return false;
        }
        for (Cookie cookie : request.getCookies()) {
            if ("OBSSESSION".equals(cookie.getName())) {
                return true;
            }
        }
        return false;
    }
}
