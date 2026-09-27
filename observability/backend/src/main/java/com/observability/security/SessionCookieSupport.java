package com.observability.security;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/** Cookie helpers for the browser session boundary. */
public final class SessionCookieSupport {

    private SessionCookieSupport() {
    }

    /**
     * Remove the server session cookie when a client presents an expired or
     * invalid session.  The cookie is HttpOnly, so the browser cannot repair
     * the stale value from JavaScript before the next login attempt.
     */
    public static void clearSessionCookie(HttpServletResponse response) {
        response.addHeader("Set-Cookie",
                "OBSSESSION=; Max-Age=0; Path=/; HttpOnly; SameSite=Lax");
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
