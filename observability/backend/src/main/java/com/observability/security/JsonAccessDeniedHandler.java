package com.observability.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;

import java.io.IOException;

/** JSON 403 responses, with a distinct code for invalid/missing CSRF. */
public final class JsonAccessDeniedHandler implements AccessDeniedHandler {

    private final JsonSecurityResponseWriter writer;

    public JsonAccessDeniedHandler(JsonSecurityResponseWriter writer) {
        this.writer = writer;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException, ServletException {
        if (accessDeniedException instanceof CsrfException) {
            writer.write(response, HttpServletResponse.SC_FORBIDDEN, 403002, "CSRF_INVALID");
            return;
        }
        writer.write(response, HttpServletResponse.SC_FORBIDDEN, 403001, "ACCESS_DENIED");
    }
}
