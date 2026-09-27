package com.observability.security;

import com.observability.dto.ApiResponse;
import com.observability.security.dto.AuthUserResponse;
import com.observability.service.SettingsService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

import java.io.IOException;

/** Completes login state transitions and returns the safe user projection. */
public final class JsonAuthenticationSuccessHandler implements AuthenticationSuccessHandler {

    private final SecuritySessionService sessionService;
    private final JsonSecurityResponseWriter writer;
    private final SessionRegistry sessionRegistry;
    private final SettingsService settingsService;

    public JsonAuthenticationSuccessHandler(SecuritySessionService sessionService,
                                            JsonSecurityResponseWriter writer,
                                            SessionRegistry sessionRegistry,
                                            SettingsService settingsService) {
        this.sessionService = sessionService;
        this.writer = writer;
        this.sessionRegistry = sessionRegistry;
        this.settingsService = settingsService;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        try {
            CurrentUserPrincipal principal = sessionService.recordLoginSuccess(authentication, request);
            writer.write(response, HttpServletResponse.SC_OK,
                    ApiResponse.ok(AuthUserResponse.from(principal, settingsService.isAiInsightsEnabled(),
                            settingsService.isRedactUserData())));
        } catch (RuntimeException failure) {
            failClosed(request);
            writer.write(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    500001, "AUTHENTICATION_STATE_UNAVAILABLE");
        }
    }

    private void failClosed(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session == null) {
            return;
        }
        String sessionId = session.getId();
        SessionInformation information = sessionRegistry.getSessionInformation(sessionId);
        if (information != null) {
            information.expireNow();
        }
        sessionRegistry.removeSessionInformation(sessionId);
        try {
            session.invalidate();
        } catch (IllegalStateException ignored) {
            // The container may have invalidated the session while expiring it.
        }
    }
}
