package com.observability.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

import java.io.IOException;

/** Records failure/lockout state while preserving one generic external response. */
public final class JsonAuthenticationFailureHandler implements AuthenticationFailureHandler {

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
        sessionService.recordLoginFailure(request.getParameter("username"), request);
        writer.write(response, HttpServletResponse.SC_UNAUTHORIZED, 401002, "AUTHENTICATION_FAILED");
    }
}
