package com.observability.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.session.SessionInformationExpiredEvent;
import org.springframework.security.web.session.SessionInformationExpiredStrategy;

import java.io.IOException;

/** JSON response when concurrent-session control expires the oldest session. */
public final class JsonSessionInformationExpiredStrategy implements SessionInformationExpiredStrategy {

    private final JsonSecurityResponseWriter writer;

    public JsonSessionInformationExpiredStrategy(JsonSecurityResponseWriter writer) {
        this.writer = writer;
    }

    @Override
    public void onExpiredSessionDetected(SessionInformationExpiredEvent event) throws IOException {
        SessionCookieSupport.clearSessionCookie(event.getResponse());
        writer.write(event.getResponse(), HttpServletResponse.SC_UNAUTHORIZED, 401001, "AUTH_REQUIRED");
    }
}
