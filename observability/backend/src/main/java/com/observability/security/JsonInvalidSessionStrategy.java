package com.observability.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.session.InvalidSessionStrategy;

import java.io.IOException;

/** JSON response when an expired/invalid browser session is presented. */
public final class JsonInvalidSessionStrategy implements InvalidSessionStrategy {

    private final JsonSecurityResponseWriter writer;

    public JsonInvalidSessionStrategy(JsonSecurityResponseWriter writer) {
        this.writer = writer;
    }

    @Override
    public void onInvalidSessionDetected(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        SessionCookieSupport.clearSessionCookie(response);
        writer.write(response, HttpServletResponse.SC_UNAUTHORIZED, 401001, "AUTH_REQUIRED");
    }
}
