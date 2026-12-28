package com.observability.security;

import com.observability.repository.AuthUserRepository;
import com.observability.service.SettingsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.session.SessionInformationExpiredStrategy;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Explicit application and management security chains for Task 2. */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * 会话 Cookie 的 Secure 属性由部署决定，但"清除旧 Cookie"的响应头必须与下发时一致；
     * 在启动时把该配置交给 SessionCookieSupport，运行期不再变化。
     */
    @Bean
    public org.springframework.beans.factory.InitializingBean sessionCookieAttributeBinding(
            @Value("${server.servlet.session.cookie.secure:false}") boolean sessionCookieSecure) {
        return () -> SessionCookieSupport.configure(sessionCookieSecure);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins:http://localhost:3000,http://127.0.0.1:3000,http://localhost:5173,http://127.0.0.1:5173,http://localhost:8765,http://127.0.0.1:8765}")
            String configuredOrigins) {
        List<String> origins = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();
        CorsConfiguration api = new CorsConfiguration();
        api.setAllowedOrigins(origins);
        api.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        api.setAllowedHeaders(List.of("*"));
        api.setAllowCredentials(true);
        CorsConfiguration health = new CorsConfiguration(api);
        health.setAllowedMethods(List.of("GET"));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", api);
        source.registerCorsConfiguration("/health", health);
        return source;
    }

    @Bean
    public SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    @Bean
    public DaoAuthenticationProvider databaseAuthenticationProvider(
            DatabaseUserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return provider;
    }

    /**
     * The browser chain authenticates through exactly one provider.
     *
     * <p>Registering the provider is not enough: Spring Security also contributes an
     * auto-configured {@code DaoAuthenticationProvider} for the single {@code UserDetailsService}
     * bean, and {@code ProviderManager} keeps asking providers after a {@code BadCredentials}, so
     * every failed login read the user table twice and ran BCrypt twice — on precisely the path an
     * attacker loads. Supplying the manager explicitly opts out of that default.
     */
    @Bean
    public AuthenticationManager browserAuthenticationManager(
            DaoAuthenticationProvider databaseAuthenticationProvider) {
        return new ProviderManager(List.of(databaseAuthenticationProvider));
    }

    /**
     * Operations Basic must not fall through to browser accounts. With a shared default manager a
     * probe against the management port would also be tested against the interactive user store,
     * burning those accounts' lockout counters from a channel no human logs in through.
     */
    @Bean
    public AuthenticationManager operationsAuthenticationManager(
            OperationsBasicAuthenticationProvider operationsBasicAuthenticationProvider) {
        return new ProviderManager(List.of(operationsBasicAuthenticationProvider));
    }

    @Bean
    public OperationsBasicAuthenticationProvider operationsBasicAuthenticationProvider(
            @Value("${management.security.username:}") String username,
            @Value("${management.security.password:}") String password) {
        return new OperationsBasicAuthenticationProvider(username, password);
    }

    @Bean
    public ClientIdentityResolver clientIdentityResolver(
            @Value("${app.security.trusted-proxies:127.0.0.1,::1}") String configuredTrustedProxies) {
        return new ClientIdentityResolver(Arrays.stream(configuredTrustedProxies.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList());
    }

    @Bean
    public PublicIngestRateLimiter publicIngestRateLimiter(
            @Value("${OBS_INGEST_PUBLIC_RATE_LIMIT_PER_MINUTE:${app.ingest.public.rate-limit-per-minute:60}}") int limit,
            @Value("${OBS_INGEST_PUBLIC_RATE_LIMIT_MAX_KEYS:${app.ingest.public.rate-limit-max-keys:10000}}") int maxKeys) {
        // label 会进满载 WARN：两个限流器同形，出问题时得能一眼看出是哪个桶满。
        return new PublicIngestRateLimiter(limit, java.time.Clock.systemUTC(), maxKeys, "public-ingest");
    }

    @Bean
    public PublicIngestRateLimiter loginAttemptRateLimiter(
            @Value("${OBS_LOGIN_RATE_LIMIT_PER_MINUTE:${app.security.login.rate-limit-per-minute:120}}") int limit,
            @Value("${OBS_LOGIN_RATE_LIMIT_MAX_KEYS:${app.security.login.rate-limit-max-keys:10000}}") int maxKeys) {
        return new PublicIngestRateLimiter(limit, java.time.Clock.systemUTC(), maxKeys, "login-attempt");
    }

    @Bean
    public JsonSecurityResponseWriter jsonSecurityResponseWriter(
            com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new JsonSecurityResponseWriter(objectMapper);
    }

    @Bean
    public AuthenticationEntryPoint jsonAuthenticationEntryPoint(JsonSecurityResponseWriter writer) {
        return new JsonAuthenticationEntryPoint(writer);
    }

    @Bean
    public AccessDeniedHandler jsonAccessDeniedHandler(JsonSecurityResponseWriter writer,
                                                       SecurityAuditService auditService) {
        return new JsonAccessDeniedHandler(writer, auditService);
    }

    @Bean
    public JsonAuthenticationSuccessHandler jsonAuthenticationSuccessHandler(
            SecuritySessionService sessionService, JsonSecurityResponseWriter writer,
            SessionRegistry sessionRegistry, SettingsService settingsService) {
        return new JsonAuthenticationSuccessHandler(sessionService, writer, sessionRegistry, settingsService);
    }

    @Bean
    public JsonAuthenticationFailureHandler jsonAuthenticationFailureHandler(
            SecuritySessionService sessionService, JsonSecurityResponseWriter writer) {
        return new JsonAuthenticationFailureHandler(sessionService, writer);
    }

    @Bean
    public SessionInformationExpiredStrategy jsonSessionInformationExpiredStrategy(
            JsonSecurityResponseWriter writer) {
        return new JsonSessionInformationExpiredStrategy(writer);
    }

    @Bean
    @Order(1)
    public SecurityFilterChain managementSecurityFilterChain(
            HttpSecurity http,
            AuthenticationManager operationsAuthenticationManager,
            JsonSecurityResponseWriter writer) throws Exception {
        http.securityMatcher(EndpointRequest.toAnyEndpoint())
                .csrf(AbstractHttpConfigurer::disable)
                .authenticationManager(operationsAuthenticationManager)
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(EndpointRequest.to("health")).permitAll()
                        .anyRequest().hasRole("ACTUATOR_OPERATIONS"))
                .httpBasic(httpBasic -> httpBasic.realmName("observability-operations"))
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setHeader("WWW-Authenticate", "Basic realm=\"observability-operations\"");
                            writer.write(response, 401, 401001, "AUTH_REQUIRED");
                        })
                        .accessDeniedHandler(new JsonAccessDeniedHandler(writer)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain applicationSecurityFilterChain(
            HttpSecurity http,
            AuthenticationManager browserAuthenticationManager,
            JsonAuthenticationSuccessHandler successHandler,
                JsonAuthenticationFailureHandler failureHandler,
                AuthenticationEntryPoint jsonAuthenticationEntryPoint,
            AccessDeniedHandler jsonAccessDeniedHandler,
            SessionRegistry sessionRegistry,
            SessionInformationExpiredStrategy expiredStrategy,
            JsonSecurityResponseWriter writer,
            AuthUserRepository authUserRepository,
            SecurityAuditService auditService,
            ClientIdentityResolver clientIdentityResolver,
            PublicIngestRateLimiter publicIngestRateLimiter,
            PublicIngestRateLimiter loginAttemptRateLimiter,
            @Value("${OBS_INGEST_TOKEN:}") String ingestToken,
            @Value("${OBS_INGEST_SYSTEMS:ALL}") String ingestSystems,
            @Value("${OBS_INGEST_WRITERS:}") String ingestWriters,
            GraphWriterBindings graphWriters,
            com.observability.ingest.DifyNativeAdmission difyNativeAdmission,
            org.springframework.beans.factory.ObjectProvider<com.observability.metrics.OnlineMetricLedger> ledger,
            ApplicationAvailability availability,
            com.observability.ingest.NativeDiagnosticIngress nativeDiagnosticIngress,
            @Value("${server.servlet.session.timeout:30m}") java.time.Duration sessionTimeout) throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookiePath("/");
        csrfRepository.setHeaderName("X-XSRF-TOKEN");
        csrfRepository.setParameterName("_csrf");

        http.authenticationManager(browserAuthenticationManager)
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                        // 管理口（management.server.port）是独立子上下文，父链不生效——actuator 写操作
                        // H127-01（2026-10-27）：受控实验 seq-c/d/e 证明 EndpointRequest.toAnyEndpoint()
                        // 按请求 ServletContext 正确解析（业务口→主链回落、管理口→管理链），无需宽豁免；
                        // 主链对 /actuator/** 保持 CSRF 保护=失败关闭（82§25.1：宽豁免无必要证据不得保留）
                        .ignoringRequestMatchers(
                                new AntPathRequestMatcher("/api/v1/public/business-events", "POST"),
                                new AntPathRequestMatcher("/api/v1/public/answer-feedback", "POST"),
                                new AntPathRequestMatcher("/api/v1/ingest/bound-business-events", "POST"),
                                new AntPathRequestMatcher("/api/v1/ingest/purchase-flow", "POST"),
                                new AntPathRequestMatcher(com.observability.controller.ClientTimingController.PATH, "POST"),
                                new AntPathRequestMatcher("/v1/metrics", "POST"),
                                new AntPathRequestMatcher("/v1/traces", "POST"),
                                new AntPathRequestMatcher("/v1/logs", "POST"),
                                new AntPathRequestMatcher("/api/v1/metrics", "POST"),
                                new AntPathRequestMatcher("/api/v1/traces", "POST"),
                                new AntPathRequestMatcher("/api/v1/logs", "POST"),
                                new AntPathRequestMatcher("/api/v1/sessions/events", "POST"),
                                new AntPathRequestMatcher("/api/v1/sessions/events/batch", "POST"),
                                new AntPathRequestMatcher("/api/v1/business-events", "POST"),
                                new AntPathRequestMatcher("/api/v1/graph-topologies", "POST"),
                                new AntPathRequestMatcher("/api/v1/graph-runs", "POST"),
                                new AntPathRequestMatcher("/api/v1/graph-runs/lookup", "POST"))
                        .withObjectPostProcessor(new org.springframework.security.config.annotation.ObjectPostProcessor<CsrfFilter>() {
                            @Override
                            public <O extends CsrfFilter> O postProcess(O filter) {
                                filter.setAccessDeniedHandler(jsonAccessDeniedHandler);
                                return filter;
                            }
                        }))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/public/business-events", "/api/v1/public/answer-feedback")
                        .permitAll()
                        // The HMAC binding itself is the credential; the endpoint only exists
                        // while observability.bound-interaction.enabled=true.
                        .requestMatchers(HttpMethod.POST, "/api/v1/ingest/bound-business-events", "/api/v1/ingest/purchase-flow")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, com.observability.controller.ClientTimingController.PATH)
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/metrics", "/v1/traces", "/v1/logs",
                                "/api/v1/metrics", "/api/v1/traces", "/api/v1/logs",
                                "/api/v1/sessions/events",
                                "/api/v1/sessions/events/batch",
                                "/api/v1/business-events",
                                "/api/v1/graph-topologies",
                                "/api/v1/graph-runs", "/api/v1/graph-runs/lookup").hasAuthority(IngestTokenFilter.INGEST_AUTHORITY)
                        .requestMatchers("/api/v1/auth/**").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/metrics/query/batch", "/api/v1/metrics/export")
                        .hasAuthority(PermissionCodes.OBS_METRICS_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/metrics", "/api/v1/metrics/**")
                        .hasAuthority(PermissionCodes.OBS_METRICS_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/sessions", "/api/v1/sessions/**")
                        .hasAuthority(PermissionCodes.OBS_SESSION_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/sessions")
                        .hasAuthority(PermissionCodes.OBS_ADMIN_DIAGNOSTICS)
                        .requestMatchers(HttpMethod.GET, "/api/v1/traces/debug/**")
                        .hasAuthority(PermissionCodes.OBS_ADMIN_DIAGNOSTICS)
                        .requestMatchers(HttpMethod.GET, "/api/v1/source-capabilities/native-tool-count")
                        .hasAuthority(PermissionCodes.OBS_METRICS_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/source-capabilities")
                            .hasAnyAuthority(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ,
                                    PermissionCodes.OBS_SESSION_READ, PermissionCodes.OBS_TRACE_READ,
                                    PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_INSIGHT_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/traces", "/api/v1/traces/**")
                        .hasAuthority(PermissionCodes.OBS_TRACE_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/logs", "/api/v1/logs/**")
                        .hasAuthority(PermissionCodes.OBS_LOG_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/business-events/**")
                        .hasAuthority(PermissionCodes.OBS_METRICS_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/ai/debug/**")
                        .hasAuthority(PermissionCodes.OBS_ADMIN_DIAGNOSTICS)
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai/insights/refresh", "/api/v1/ai/insights/v2/refresh",
                                "/api/v1/ai/insights/v2/audit")
                        .hasAuthority(PermissionCodes.OBS_INSIGHT_ACTION)
                        .requestMatchers(HttpMethod.GET, "/api/v1/ai/prompt-versions/**")
                        .hasAuthority(PermissionCodes.OBS_PROMPT_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/ai/**")
                        .hasAuthority(PermissionCodes.OBS_INSIGHT_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai/satisfaction")
                        .hasAuthority(PermissionCodes.OBS_INSIGHT_ACTION)
                        .requestMatchers(HttpMethod.GET, "/api/v1/alerts/**")
                        .hasAuthority(PermissionCodes.OBS_ALERT_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/alerts/rules/sync-from-catalog", "/api/v1/alerts/evaluate")
                        .hasAuthority(PermissionCodes.OBS_ALERT_WRITE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/alerts/**")
                        .hasAuthority(PermissionCodes.OBS_ALERT_WRITE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/alerts/**")
                        .hasAuthority(PermissionCodes.OBS_ALERT_WRITE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/alerts/**")
                        .hasAuthority(PermissionCodes.OBS_ALERT_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/display-config", "/api/v1/display-config/capabilities")
                        .hasAuthority(PermissionCodes.OBS_DISPLAY_CONFIG_READ)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/display-config")
                        .hasAuthority(PermissionCodes.OBS_DISPLAY_CONFIG_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/dashboard/effective")
                        .hasAuthority(PermissionCodes.OBS_DASHBOARD_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/dashboard-templates/*/export")
                        .hasAuthority(PermissionCodes.OBS_DISPLAY_CONFIG_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/dashboard-templates", "/api/v1/dashboard-templates/**")
                        .hasAuthority(PermissionCodes.OBS_DISPLAY_CONFIG_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/dashboard-templates/*/preview")
                        .hasAnyAuthority(PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH, PermissionCodes.OBS_DISPLAY_CONFIG_WRITE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/dashboard-templates/*/publish",
                                "/api/v1/dashboard-templates/*/rollback",
                                "/api/v1/dashboard-templates/*/disable")
                        .hasAuthority(PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/dashboard-templates/*")
                        .hasAuthority(PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH)
                        .requestMatchers(HttpMethod.POST, "/api/v1/dashboard-templates", "/api/v1/dashboard-templates/**")
                        .hasAuthority(PermissionCodes.OBS_DISPLAY_CONFIG_WRITE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/dashboard-templates/**")
                        .hasAuthority(PermissionCodes.OBS_DISPLAY_CONFIG_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/dashboard-bindings")
                        .hasAnyAuthority(PermissionCodes.OBS_DISPLAY_CONFIG_READ, PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_USER_READ)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/dashboard-bindings/**")
                        .hasAuthority(PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/dashboard-bindings/**")
                        .hasAuthority(PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN)
                        .requestMatchers(HttpMethod.GET, "/api/v1/system-capabilities")
                        .hasAnyAuthority(PermissionCodes.OBS_DISPLAY_CONFIG_READ, PermissionCodes.OBS_DASHBOARD_READ)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/system-capabilities/**")
                        .hasAnyAuthority(PermissionCodes.OBS_SETTINGS_WRITE, PermissionCodes.OBS_DISPLAY_CONFIG_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/metric-dictionary/**")
                        .hasAuthority(PermissionCodes.OBS_METRIC_DICT_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/metric-dictionary/publish", "/api/v1/metric-dictionary/restore")
                        .hasAuthority(PermissionCodes.OBS_METRIC_DICT_PUBLISH)
                        .requestMatchers(HttpMethod.POST, "/api/v1/metric-dictionary/**")
                        .hasAuthority(PermissionCodes.OBS_METRIC_DICT_WRITE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/metric-dictionary/**")
                        .hasAuthority(PermissionCodes.OBS_METRIC_DICT_WRITE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/metric-dictionary/**")
                        .hasAuthority(PermissionCodes.OBS_METRIC_DICT_WRITE)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/settings")
                        .hasAuthority(PermissionCodes.OBS_SETTINGS_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/settings", "/api/v1/settings/**")
                        .hasAuthority(PermissionCodes.OBS_SETTINGS_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai/prompt-versions/**")
                        .hasAuthority(PermissionCodes.OBS_PROMPT_WRITE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/ai/prompt-versions/**")
                        .hasAuthority(PermissionCodes.OBS_PROMPT_WRITE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/ai/prompt-versions/**")
                        .hasAuthority(PermissionCodes.OBS_PROMPT_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/invocations", "/api/v1/invocations/**")
                        .hasAuthority(PermissionCodes.OBS_INSIGHT_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/security/users")
                        .hasAuthority(PermissionCodes.OBS_USER_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/security/users/*/effective-access")
                        .hasAnyAuthority(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_USER_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/security/users/*/scope-pairs")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/security/users/*/scope-pairs")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/security/users/*/migrate-legacy-to-role")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/security/users", "/api/v1/security/users/**")
                        .hasAuthority(PermissionCodes.OBS_USER_WRITE)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/security/users/**")
                        .hasAuthority(PermissionCodes.OBS_USER_WRITE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/security/users/**")
                        .hasAuthority(PermissionCodes.OBS_USER_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/security/roles", "/api/v1/security/permissions")
                        .hasAuthority(PermissionCodes.OBS_ROLE_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/security/systems")
                        .hasAnyAuthority(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_USER_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/security/roles", "/api/v1/security/roles/*/access-preview")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/security/roles/**")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/security/roles/**")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/security/access-migration/**")
                        .hasAuthority(PermissionCodes.OBS_ROLE_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/security/access-migration/**")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers(HttpMethod.GET, "/api/v1/security/audit-events")
                        .hasAuthority(PermissionCodes.OBS_SECURITY_AUDIT_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/graph-definitions")
                        .hasAuthority(PermissionCodes.OBS_TRACE_READ)
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/system-scope")
                        .hasAuthority(PermissionCodes.OBS_ROLE_READ)
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/system-scope")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/admin/system-scope")
                        .hasAuthority(PermissionCodes.OBS_ROLE_WRITE)
                        .requestMatchers("/api/v1/admin/**")
                        .hasAuthority(PermissionCodes.OBS_ADMIN_DIAGNOSTICS)
                        .requestMatchers("/actuator/**").denyAll()
                        .requestMatchers("/h2-console/**").denyAll()
                        .requestMatchers("/api/v1/**", "/v1/**").denyAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(jsonAuthenticationEntryPoint)
                        .accessDeniedHandler(jsonAccessDeniedHandler))
                .formLogin(form -> form
                        .loginProcessingUrl("/api/v1/auth/login")
                        .usernameParameter("username")
                        .passwordParameter("password")
                        .successHandler(successHandler)
                        .failureHandler(failureHandler)
                        .permitAll())
                .logout(logout -> logout
                        .logoutRequestMatcher(new AntPathRequestMatcher("/api/v1/auth/logout", "POST"))
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("OBSSESSION", "XSRF-TOKEN")
                        .logoutSuccessHandler((request, response, authentication) -> {
                            if (authentication == null) {
                                writer.write(response, 401, 401001, "AUTH_REQUIRED");
                                return;
                            }
                            if (authentication.getPrincipal() instanceof CurrentUserPrincipal principal) {
                                try {
                                    auditService.record(principal, "LOGOUT", "AUTH_USER",
                                            String.valueOf(principal.getUserId()), "SUCCESS",
                                            java.util.Map.of(), request);
                                } catch (RuntimeException ignored) {
                                    // Logout must succeed even when the audit write fails.
                                }
                            }
                            writer.write(response, 200, com.observability.dto.ApiResponse.ok(null));
                        }))
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.changeSessionId())
                        // 2026-12-14 修复（登录页永久锁死）：不再把"会话 ID 已失效"整请求 401。
                        // 原 invalidSessionStrategy 对携带失效 OBSSESSION 的**匿名入口**
                        // （GET /api/v1/auth/csrf、POST /api/v1/auth/login）同样返回 401 并清 Cookie，
                        // 登录页拿不到 CSRF、登录 POST 根本不发，用户只看到"用户名或密码错误"；
                        // 且浏览器 A/B/C 实测：任意未知会话 ID 本应退化为匿名（200）。
                        // 去掉策略后失效会话按匿名处理，受保护接口仍由 AuthenticationEntryPoint 401。
                        .maximumSessions(3)
                        .maxSessionsPreventsLogin(false)
                        .sessionRegistry(sessionRegistry)
                        .expiredSessionStrategy(expiredStrategy));

        http.addFilterBefore(new SessionTimeoutFilter(sessionTimeout, jsonAuthenticationEntryPoint),
                org.springframework.security.web.context.SecurityContextHolderFilter.class);
        http.addFilterBefore(new PublicIngestGuardFilter(publicIngestRateLimiter, clientIdentityResolver, writer),
                CsrfFilter.class);
        http.addFilterBefore(new LoginAttemptGuardFilter(loginAttemptRateLimiter, clientIdentityResolver, writer),
                UsernamePasswordAuthenticationFilter.class);
        http.addFilterBefore(new IngestTokenFilter(ingestToken, writer, parseIngestSystems(ingestSystems),
                        nativeDiagnosticIngress, () -> availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC, ingestWriters,
                        ledger.getIfAvailable() == null ? "" : ledger.getObject().system(), false, graphWriters,
                        difyNativeAdmission.system()),
                AuthorizationFilter.class);
        http.addFilterAfter(new AuthVersionFilter(authUserRepository, sessionRegistry, writer),
                org.springframework.security.web.context.SecurityContextHolderFilter.class);
        http.addFilterAfter(new MustChangePasswordFilter(jsonAccessDeniedHandler),
                org.springframework.security.web.access.intercept.AuthorizationFilter.class);
        http.addFilterAfter(new NoStoreAuthenticationResponseFilter(), MustChangePasswordFilter.class);
        return http.build();
    }

    static Set<String> parseIngestSystems(String raw) {
        Set<String> systems = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return Set.of(IngestServicePrincipal.ALL_SYSTEMS);
        }
        if ("ALL".equalsIgnoreCase(raw.trim()) || "*".equals(raw.trim())) return Set.of(IngestServicePrincipal.ALL_SYSTEMS);
        if ("NONE".equalsIgnoreCase(raw.trim())) return Set.of();
        for (String part : raw.split(",")) {
            String system = part.trim();
            if (!system.isEmpty()) {
                if (!com.observability.ingest.SystemIdentifiers.system(system) || "ALL".equalsIgnoreCase(system) || "NONE".equalsIgnoreCase(system)) {
                    throw new IllegalArgumentException("Invalid explicit ingest system scope");
                }
                systems.add(system);
            }
        }
        if (systems.isEmpty()) throw new IllegalArgumentException("Empty explicit ingest system scope");
        return Set.copyOf(systems);
    }
}
