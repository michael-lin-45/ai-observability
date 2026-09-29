package com.observability.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;

import java.io.IOException;
import java.util.Map;

/** JSON 403 responses, with a distinct code for invalid/missing CSRF. */
public final class JsonAccessDeniedHandler implements AccessDeniedHandler {

    private final JsonSecurityResponseWriter writer;
    private final SecurityAuditService auditService;

    public JsonAccessDeniedHandler(JsonSecurityResponseWriter writer) {
        this(writer, null);
    }

    public JsonAccessDeniedHandler(JsonSecurityResponseWriter writer, SecurityAuditService auditService) {
        this.writer = writer;
        this.auditService = auditService;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException, ServletException {
        boolean csrfInvalid = accessDeniedException instanceof CsrfException;
        auditDeniedRequest(request, csrfInvalid);
        if (csrfInvalid) {
            writer.write(response, HttpServletResponse.SC_FORBIDDEN, 403002, "CSRF_INVALID");
            return;
        }
        writer.write(response, HttpServletResponse.SC_FORBIDDEN, 403001, "ACCESS_DENIED");
    }

    /**
     * 总体方案 §11's 拒绝访问摘要.  Only denials carrying an identified human principal are
     * recorded: an anonymous caller can reach this handler solely through a CSRF rejection, so
     * auditing that branch would let an unauthenticated client grow the audit table at will while
     * producing nothing attributable.
     */
    private void auditDeniedRequest(HttpServletRequest request, boolean csrfInvalid) {
        if (auditService == null || !isApiPath(request)) {
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication != null && authentication.getPrincipal() instanceof CurrentUserPrincipal principal)) {
            return;
        }
        try {
            java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
            details.put("reason", csrfInvalid ? "CSRF_INVALID" : "SCOPE_OR_AUTHORITY_DENIED");
            String requestedSystem = request.getParameter("systemKey");
            if (requestedSystem != null && !requestedSystem.isBlank()) {
                // Sanitized by the audit allowlist's system-key shape; free text never lands.
                details.put("deniedSystemKey", requestedSystem.trim());
            }
            auditService.record(principal, csrfInvalid ? "CSRF_INVALID" : "ACCESS_DENIED",
                    "REQUEST", targetPath(request), "DENIED", details, request);
        } catch (RuntimeException ignored) {
            // A denial summary is evidence, not a gate: an audit outage must never
            // downgrade the 403 into a 500 or, worse, into an allowed request.
        }
    }

    private static boolean isApiPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path != null && (path.startsWith("/api/v1/") || path.startsWith("/v1/"));
    }

    private static String targetPath(HttpServletRequest request) {
        String contextPath = request.getContextPath();
        String path = request.getRequestURI();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        int query = path.indexOf('?');
        return query < 0 ? path : path.substring(0, query);
    }
}
