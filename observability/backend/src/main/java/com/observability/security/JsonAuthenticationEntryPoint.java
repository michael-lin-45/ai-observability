package com.observability.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

/** JSON 401 for API requests instead of Spring Security's HTML login redirect. */
public final class JsonAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final JsonSecurityResponseWriter writer;

    public JsonAuthenticationEntryPoint(JsonSecurityResponseWriter writer) {
        this.writer = writer;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException, ServletException {
        if (SessionCookieSupport.hasSessionCookie(request)) {
            SessionCookieSupport.clearSessionCookie(response);
        }
        writer.write(response, HttpServletResponse.SC_UNAUTHORIZED, 401001, "AUTH_REQUIRED");
    }
}
