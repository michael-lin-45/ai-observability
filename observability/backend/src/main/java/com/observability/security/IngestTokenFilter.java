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

    private final java.util.Map<String, IngestServicePrincipal> writers;
    private final BooleanSupplier acceptingTraffic;
    private final String configuredToken;
    private final JsonSecurityResponseWriter responseWriter;
    private final Set<String> allowedSystems;
    private final com.observability.ingest.NativeDiagnosticIngress diagnostics;
    private final boolean m3Only;
    private final String difySystem;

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
        this(configuredToken, responseWriter, allowedSystems, diagnostics, acceptingTraffic, "");
    }

    IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter,
                      Set<String> allowedSystems, com.observability.ingest.NativeDiagnosticIngress diagnostics,
                      BooleanSupplier acceptingTraffic, String bindings) {
        this(configuredToken, responseWriter, allowedSystems, diagnostics, acceptingTraffic, bindings, "");
    }

    IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter,
                      Set<String> allowedSystems, com.observability.ingest.NativeDiagnosticIngress diagnostics,
                      BooleanSupplier acceptingTraffic, String bindings, String onlineSystem) {
        this(configuredToken, responseWriter, allowedSystems, diagnostics, acceptingTraffic, bindings, onlineSystem, false);
    }

    IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter,
                      Set<String> allowedSystems, com.observability.ingest.NativeDiagnosticIngress diagnostics,
                      BooleanSupplier acceptingTraffic, String bindings, String onlineSystem, boolean m3Only) {
        this(configuredToken, responseWriter, allowedSystems, diagnostics, acceptingTraffic, bindings,
                onlineSystem, m3Only, new GraphWriterBindings(""));
    }

    IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter,
                      Set<String> allowedSystems, com.observability.ingest.NativeDiagnosticIngress diagnostics,
                      BooleanSupplier acceptingTraffic, String bindings, String onlineSystem, boolean m3Only,
                      GraphWriterBindings graphWriters) {
        this(configuredToken, responseWriter, allowedSystems, diagnostics, acceptingTraffic,
                bindings, onlineSystem, m3Only, graphWriters, "");
    }

    IngestTokenFilter(String configuredToken, JsonSecurityResponseWriter responseWriter,
                      Set<String> allowedSystems, com.observability.ingest.NativeDiagnosticIngress diagnostics,
                      BooleanSupplier acceptingTraffic, String bindings, String onlineSystem, boolean m3Only,
                      GraphWriterBindings graphWriters, String difySystem) {
        this.m3Only = m3Only;
        this.difySystem = difySystem;
        this.acceptingTraffic = java.util.Objects.requireNonNull(acceptingTraffic);
        this.diagnostics=java.util.Objects.requireNonNull(diagnostics);
        this.configuredToken = configuredToken == null ? "" : configuredToken;
        this.responseWriter = responseWriter;
        this.allowedSystems = allowedSystems == null ? Set.of() : Set.copyOf(allowedSystems);
        writers = parseBindings(bindings, this.allowedSystems, this.configuredToken, onlineSystem, difySystem);
        graphWriters.validate(writers.values());
        graphWriters.requireDifyOwner(difySystem);
    }

    // One high-entropy bearer per registered writer. A configured route never falls back
    // to the shared Collector credential. No secret or digest in a principal or error.
    static java.util.Map<String, IngestServicePrincipal> parseBindings(String bindings, Set<String> systems, String shared) {
        return parseBindings(bindings, systems, shared, "");
    }

    static java.util.Map<String, IngestServicePrincipal> parseBindings(String bindings, Set<String> systems,
                                                                       String shared, String onlineSystem) {
        return parseBindings(bindings, systems, shared, onlineSystem, "");
    }

    private static java.util.Map<String, IngestServicePrincipal> parseBindings(String bindings, Set<String> systems,
            String shared, String onlineSystem, String difySystem) {
        if (bindings.isEmpty() && difySystem.isEmpty()) return java.util.Map.of();
        var result = new java.util.HashMap<String, IngestServicePrincipal>();
        var owners = new java.util.HashSet<String>();
        for (String entry : bindings.split(",", -1)) {
            String[] fields = entry.split(":", -1);
            if (fields.length != 3 || !fields[0].matches("[a-f0-9]{64}") || fields[0].equals(digest(shared))
                    || (fields[1].equals(difySystem) && !Set.of("df-agent", "df-native").contains(fields[2]))
                    || !owners.add(fields[1].equals(onlineSystem) || fields[1].equals(difySystem)
                            ? fields[1] + ":" + fields[2] : fields[1])
                    || !systems.contains(fields[1]) || !fields[1].matches("[a-zA-Z0-9_.-]{1,128}")
                    || !fields[2].matches("[a-zA-Z0-9_.-]{1,128}") || result.containsKey(fields[0])) {
                throw new IllegalStateException("INVALID_INGEST_WRITER_BINDING");
            }
            result.put(fields[0], new IngestServicePrincipal("telemetry-ingest", Set.of(fields[1]), fields[2]));
        }
        if (!difySystem.isEmpty() && !(owners.contains(difySystem + ":df-agent")
                && owners.contains(difySystem + ":df-native"))) {
            throw new IllegalStateException("DIFY_NATIVE_WRITERS_NOT_REGISTERED");
        }
        return java.util.Map.copyOf(result);
    }

    static String digest(String token) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() { return false; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (m3Only ? !"POST".equals(request.getMethod()) || !"/v1/m3/events".equals(applicationPath(request))
                : !isMachinePost(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        request.removeAttribute(com.observability.ingest.NativeDiagnosticIngress.REQUEST_ATTRIBUTE);
        String presented = bearerToken(request.getHeader("Authorization"));
        String route = applicationPath(request);
        boolean bound = m3Only || !writers.isEmpty() && (route.endsWith("/metrics") || route.endsWith("/traces")
                || route.endsWith("/logs") || route.startsWith("/api/v1/sessions/events"));
        boolean graph = route.equals("/api/v1/graph-runs") || route.equals("/api/v1/graph-topologies")
                || route.equals("/api/v1/graph-runs/lookup");
        var writer = (bound || graph) && presented != null && presented.length() >= 32 ? writers.get(digest(presented)) : null;
        boolean shared=!bound && !configuredToken.isBlank()&&presented!=null&&constantTimeEquals(configuredToken,presented);
        boolean tracePost=Set.of("/v1/traces","/api/v1/traces").contains(applicationPath(request));
        if (writer != null && !difySystem.isEmpty() && writer.allowedSystems().equals(Set.of(difySystem))
                && "df-native".equals(writer.writer()) && !tracePost) {
            responseWriter.write(response, HttpServletResponse.SC_FORBIDDEN, 403001, "INGEST_WRITER_DENIED");
            return;
        }
        var diagnostic=(!bound && !shared && tracePost)?diagnostics.authenticate(presented):java.util.Optional.<com.observability.ingest.NativeDiagnosticIngress.RequestContext>empty();
        if (writer == null && !shared && diagnostic.isEmpty()) {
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
                writer != null ? writer : new IngestServicePrincipal(diagnostic.isPresent()?"native-diagnostic-trace":"telemetry-ingest", diagnostic.isPresent()?diagnostic.get().allowedSystems():allowedSystems),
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
                || "/api/v1/graph-runs".equals(path)
                || "/api/v1/graph-runs/lookup".equals(path);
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
