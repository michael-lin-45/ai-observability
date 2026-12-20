package com.observability.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;
import com.observability.ingest.OtlpProtocolError;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.Set;

/**
 * Authenticates only the exact machine-ingest POST roots with a dedicated
 * environment token.  It never creates a human principal or persists a
 * service identity into the browser session.
 */
public final class IngestTokenFilter extends OncePerRequestFilter {

    public static final String INGEST_AUTHORITY = "INGEST_TELEMETRY";
    public static final String INGEST_TOKEN_PROPERTY = "OBS_INGEST_TOKEN";
    private static final String BEARER_PREFIX = "Bearer ";

    private final BooleanSupplier acceptingTraffic;
    private final String configuredToken;
    private final JsonSecurityResponseWriter responseWriter;
    private final Set<String> allowedSystems;
    private final com.observability.ingest.NativeDiagnosticIngress diagnostics;

    public IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter) {
        this(configuredToken, responseWriter, Set.of(IngestServicePrincipal.ALL_SYSTEMS));
    }

    public IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter,
                              Set<String> allowedSystems) {
        this(configuredToken,responseWriter,allowedSystems,com.observability.ingest.NativeDiagnosticIngress.disabled());
    }

    public IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter, Set<String> allowedSystems, com.observability.ingest.NativeDiagnosticIngress diagnostics) {
        this(configuredToken, responseWriter, allowedSystems, diagnostics, () -> true);
    }

    IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter,
                      Set<String> allowedSystems, com.observability.ingest.NativeDiagnosticIngress diagnostics,
                      BooleanSupplier acceptingTraffic) {
        this.acceptingTraffic = java.util.Objects.requireNonNull(acceptingTraffic);
        this.diagnostics=java.util.Objects.requireNonNull(diagnostics);
        this.configuredToken = configuredToken == null ? "" : configuredToken;
        this.responseWriter = responseWriter;
        this.allowedSystems = allowedSystems == null ? Set.of() : Set.copyOf(allowedSystems);
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() { return false; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!isMachinePost(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        request.removeAttribute(com.observability.ingest.NativeDiagnosticIngress.REQUEST_ATTRIBUTE);
        String presented = bearerToken(request.getHeader("Authorization"));
        boolean shared=!configuredToken.isBlank()&&presented!=null&&constantTimeEquals(configuredToken,presented);
        boolean tracePost=Set.of("/v1/traces","/api/v1/traces").contains(applicationPath(request));
        var diagnostic=(!shared&&tracePost)?diagnostics.authenticate(presented):java.util.Optional.<com.observability.ingest.NativeDiagnosticIngress.RequestContext>empty();
        if (!shared && diagnostic.isEmpty()) {
            String path = applicationPath(request);
            boolean otlp = Set.of("/v1/traces", "/v1/logs", "/v1/metrics",
                    "/api/v1/traces", "/api/v1/logs", "/api/v1/metrics").contains(path);
            if (otlp && OtlpProtocolError.isBinary(request))
                OtlpProtocolError.write(request, response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_REQUIRED");
            else responseWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, 401001, "AUTH_REQUIRED");
            return;
        }

        // The web server can accept connections before schema and tenant runners finish.
        // Authenticate first, then let senders retry without touching any fact tables.
        if (!acceptingTraffic.getAsBoolean()) {
            if (OtlpProtocolError.isBinary(request)) {
                OtlpProtocolError.write(request, response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "NOT_READY");
            } else {
                responseWriter.write(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, 503001, "NOT_READY");
            }
            return;
        }

        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                new IngestServicePrincipal(diagnostic.isPresent()?"native-diagnostic-trace":"telemetry-ingest", diagnostic.isPresent()?diagnostic.get().allowedSystems():allowedSystems),
                null,
                List.of(new SimpleGrantedAuthority(INGEST_AUTHORITY)));
        ((UsernamePasswordAuthenticationToken) authentication)
                .setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        var securityContext = SecurityContextHolder.getContext();
        Authentication previous = securityContext.getAuthentication();
        securityContext.setAuthentication(authentication);
        diagnostic.ifPresent(context->request.setAttribute(com.observability.ingest.NativeDiagnosticIngress.REQUEST_ATTRIBUTE,context));
        try {
            filterChain.doFilter(request, response);
        } finally {
            // SecurityContextPersistenceFilter may save the context after this
            // filter returns; never let the service identity enter a browser
            // Session or replace the human context that was loaded for it.
            request.removeAttribute(com.observability.ingest.NativeDiagnosticIngress.REQUEST_ATTRIBUTE);
            diagnostic.ifPresent(com.observability.ingest.NativeDiagnosticIngress.RequestContext::close);
            securityContext.setAuthentication(previous);
        }
    }

    public static boolean isMachinePost(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return false;
        }
        String path = applicationPath(request);
        return "/v1/metrics".equals(path)
                || "/v1/traces".equals(path)
                || "/v1/logs".equals(path)
                || "/api/v1/metrics".equals(path)
                || "/api/v1/traces".equals(path)
                || "/api/v1/logs".equals(path)
                || "/api/v1/sessions/events".equals(path)
                || "/api/v1/sessions/events/batch".equals(path)
                || "/api/v1/business-events".equals(path)
                || "/api/v1/graph-topologies".equals(path)
                || "/api/v1/graph-runs".equals(path);
    }

    private static String applicationPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return path;
    }

    static String bearerToken(String authorization) {
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String value = authorization.substring(BEARER_PREFIX.length()).trim();
        return value.isEmpty() ? null : value;
    }

    static boolean constantTimeEquals(String expected, String presented) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8));
    }
}
