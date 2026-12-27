package com.observability.security;

import com.observability.ingest.NativeDiagnosticIngress;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

import java.util.Set;

/** A single machine endpoint. Only the listed unrelated operations fall through to normal security. */
@Configuration(proxyBeanMethods = false)
@Profile({"m3-dify", "m3-dify-dual"})
class M3Security {
    private static final Set<String> NORMAL_POSTS = Set.of(
            "/v1/metrics", "/api/v1/metrics", "/api/v1/metrics/query/batch", "/api/v1/metrics/export",
            "/api/v1/admin/m1/seal", "/api/v1/admin/m1/test/control", "/api/v1/admin/system-scope");

    private static boolean isolate(HttpServletRequest request) {
        if (Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod())) return false;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.startsWith("/api/v1/auth/") || path.startsWith("/api/v1/security/")
                || path.equals("/api/v1/admin/system-scope")) return false;
        return !"POST".equals(request.getMethod()) || !NORMAL_POSTS.contains(path);
    }

    @Bean
    @Order(-1)
    SecurityFilterChain m3Isolation(HttpSecurity http, Environment env, ApplicationAvailability readiness,
                                    JsonSecurityResponseWriter errors) throws Exception {
        var writer = new IngestTokenFilter(env.getProperty("OBS_INGEST_TOKEN", ""), errors,
                SecurityConfig.parseIngestSystems(env.getRequiredProperty("OBS_INGEST_SYSTEMS")),
                NativeDiagnosticIngress.disabled(),
                () -> readiness.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC,
                env.getRequiredProperty("OBS_INGEST_WRITERS"), env.getRequiredProperty("observability.m1.system"), true);
        return http.securityMatcher(M3Security::isolate)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .addFilterBefore(writer, AuthorizationFilter.class)
                .authorizeHttpRequests(a -> a.requestMatchers(org.springframework.http.HttpMethod.POST, "/v1/m3/events")
                        .hasAuthority(IngestTokenFilter.INGEST_AUTHORITY).anyRequest().denyAll())
                .exceptionHandling(e -> e.authenticationEntryPoint((req, rsp, cause) ->
                        errors.write(rsp, 403, 403001, "M3_WRITE_DENIED")))
                .build();
    }
}
