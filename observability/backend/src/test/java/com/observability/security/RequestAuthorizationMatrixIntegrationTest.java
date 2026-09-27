package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real request-method/path authorization matrix for Task 3.
 * These tests intentionally use DB users and form login; mock users would not
 * prove the application FilterChain or authVersion boundary.
 */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:task3-matrix;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "spring.task.scheduling.enabled=false"
        })
@AutoConfigureMockMvc
class RequestAuthorizationMatrixIntegrationTest {

    private static final String BOOTSTRAP_USERNAME = "task3-bootstrap-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();
    private static final String INGEST_TOKEN = "task3-ingest-" + UUID.randomUUID();
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthRoleRepository roleRepository;

    @Autowired
    private AuthUserRepository userRepository;

    @Autowired
    private AlertRuleRepository alertRuleRepository;

    @Autowired
    private BusinessEventRepository businessEventRepository;

    @Autowired
    private AuthPermissionRepository permissionRepository;

    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private String password;

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
        registry.add("OBS_INGEST_TOKEN", () -> INGEST_TOKEN);
    }

    @BeforeEach
    void setUp() {
        password = randomPassword();
        assertThat(userRepository.findByUsername(BOOTSTRAP_USERNAME)).isPresent();
    }

    @Test
    void anonymousCannotReadQueriesOrDiagnostics() throws Exception {
        mockMvc.perform(get("/api/v1/metrics/catalog"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/sessions"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/diagnostics/dead-keys"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void viewerCanReadMonitoringButCannotWriteOrManageSecurity() throws Exception {
        AuthUser viewer = createUser("VIEWER");
        MockHttpSession session = login(viewer, password);

        mockMvc.perform(get("/api/v1/metrics/catalog").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/sessions").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/traces/health").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/logs").session(session))
                .andExpect(status().isOk());

        CsrfContext csrf = csrf(session);
        mockMvc.perform(post("/api/v1/metrics/query/batch").session(session)
                        .cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType("application/json")
                        .content("{\"metricIds\":[\"RUN-001\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/v1/settings").session(session)
                        .cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType("application/json").content("{\"redactUserData\":true}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/display-config").session(session)
                        .cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        long alertRulesBefore = alertRuleRepository.count();
        mockMvc.perform(post("/api/v1/alerts/rules").session(session)
                        .cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType("application/json")
                        .content("{\"ruleName\":\"task3-viewer-rule\",\"metricId\":\"RUN-001\"}"))
                .andExpect(status().isForbidden());
        assertThat(alertRuleRepository.count()).isEqualTo(alertRulesBefore);
        mockMvc.perform(get("/api/v1/security/users").session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/security/roles").session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    void operatorCanReachOperationalReadButNotSecurityAdministration() throws Exception {
        AuthUser operator = createUser("OPERATOR");
        MockHttpSession session = login(operator, password);

        mockMvc.perform(get("/api/v1/alerts/rules").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/ai/insights-report").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/security/users").session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/security/roles").session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/diagnostics/dead-keys").session(session))
                .andExpect(status().isForbidden());

        long before = alertRuleRepository.count();
        CsrfContext csrf = csrf(session);
        mockMvc.perform(post("/api/v1/alerts/rules").session(session)
                        .cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType("application/json")
                        .content("{\"ruleName\":\"task3-operator-rule\",\"metricId\":\"RUN-001\","
                                + "\"severity\":\"WARNING\"}"))
                .andExpect(status().isOk());
        assertThat(alertRuleRepository.count()).isEqualTo(before + 1);
    }

    @Test
    void superAdminCanReachSecurityBoundary() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN");
        MockHttpSession session = login(admin, password);

        mockMvc.perform(get("/api/v1/security/users").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/security/roles").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/diagnostics/dead-keys").session(session))
                .andExpect(status().isOk());
    }

    @Test
    void exactMachinePostIsNotConfusedWithMetricQueryPrefix() throws Exception {
        String body = "{}";
        mockMvc.perform(post("/v1/metrics").contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/metrics").contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/metrics/catalog")
                        .header("Authorization", "Bearer " + INGEST_TOKEN))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/metrics/catalog"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/v1/metrics")
                        .header("Authorization", "Bearer " + INGEST_TOKEN)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/metrics")
                        .header("Authorization", "Bearer " + INGEST_TOKEN)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk());
    }

    @Test
    void humanSessionCannotSatisfyMachineIngestAndIngestCannotQuery() throws Exception {
        AuthUser viewer = createUser("VIEWER");
        MockHttpSession session = login(viewer, password);

        mockMvc.perform(post("/v1/logs").session(session)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/sessions").header("Authorization", "Bearer " + INGEST_TOKEN))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validMachineTokenTakesTheMachineBoundaryBeforeAStaleHumanSession() throws Exception {
        AuthUser viewer = createUser("VIEWER");
        MockHttpSession session = login(viewer, password);
        AuthUser changed = userRepository.findById(viewer.getId()).orElseThrow();
        changed.setAuthVersion(changed.getAuthVersion() + 1);
        userRepository.saveAndFlush(changed);

        mockMvc.perform(post("/v1/logs").session(session)
                        .header("Authorization", "Bearer " + INGEST_TOKEN)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/metrics/catalog").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void publicPostSkipsHumanAuthVersionLookupEvenWithStaleSessionCookie() throws Exception {
        AuthUser viewer = createUser("VIEWER");
        MockHttpSession session = login(viewer, password);
        AuthUser changed = userRepository.findById(viewer.getId()).orElseThrow();
        changed.setAuthVersion(changed.getAuthVersion() + 1);
        userRepository.saveAndFlush(changed);

        String body = "{\"event_id\":\"task3-public-stale-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/stale\"}";
        long before = businessEventRepository.count();
        mockMvc.perform(post("/api/v1/public/business-events").session(session)
                        .with(remote("198.51.100.91"))
                        .contentType("application/json").content(body))
                .andExpect(status().isAccepted());
        assertThat(businessEventRepository.count()).isEqualTo(before + 1);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void onlyExactPublicPostBypassesMustChangeButProtectedReadsAndLegacyWritesStillEnforceIt() throws Exception {
        AuthUser bootstrap = createUser("VIEWER", true);
        MockHttpSession session = login(bootstrap, password);
        String publicBody = "{\"event_id\":\"task3-must-change-public-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/must-change\"}";
        String legacyBody = "{\"event_id\":\"task3-must-change-legacy-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/must-change-legacy\"}";
        long before = businessEventRepository.count();

        mockMvc.perform(post("/api/v1/public/business-events").session(session)
                        .with(remote("198.51.100.92"))
                        .contentType("application/json").content(publicBody))
                .andExpect(status().isAccepted());
        mockMvc.perform(post("/api/v1/business-events").session(session)
                        .with(remote("198.51.100.93"))
                        .contentType("application/json").content(legacyBody))
                .andExpect(status().isForbidden());
        assertThat(businessEventRepository.count()).isEqualTo(before + 1);

        mockMvc.perform(get("/api/v1/metrics/catalog").session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    void staleHumanSessionDoesNotBlockPublicOrMachineDomainButProtectedReadExpires() throws Exception {
        AuthUser viewer = createUser("VIEWER");
        StaleMockHttpSession session = loginWithStaleSession(viewer, password);
        String body = "{\"event_id\":\"task3-stale-domain-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/stale-domain\"}";

        mockMvc.perform(post("/api/v1/public/business-events").session(session)
                        .with(remote("198.51.100.94"))
                        .contentType("application/json").content(body))
                .andExpect(status().isAccepted());
        mockMvc.perform(post("/v1/logs").session(session)
                        .header("Authorization", "Bearer " + INGEST_TOKEN)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/metrics/catalog").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void specificPromptAndTraceDebugAuthoritiesDoNotRequireBroadReadAuthority() throws Exception {
        AuthRole promptRole = customRole("OBS_PROMPT_READ");
        AuthUser promptUser = createUser(promptRole);
        MockHttpSession promptSession = login(promptUser, password);
        mockMvc.perform(get("/api/v1/ai/prompt-versions").session(promptSession))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/ai/debug/metric-names").session(promptSession))
                .andExpect(status().isForbidden());

        AuthRole diagnosticsRole = customRole("OBS_ADMIN_DIAGNOSTICS");
        AuthUser diagnosticsUser = createUser(diagnosticsRole);
        MockHttpSession diagnosticsSession = login(diagnosticsUser, password);
        mockMvc.perform(get("/api/v1/traces/debug/span-stats").session(diagnosticsSession))
                .andExpect(status().isOk());
    }

    @Test
    void authVersionMismatchAndDisabledOrDeletedUserInvalidateEstablishedSession() throws Exception {
        AuthUser user = createUser("VIEWER");
        MockHttpSession versionSession = login(user, password);
        AuthUser changed = userRepository.findById(user.getId()).orElseThrow();
        changed.setAuthVersion(changed.getAuthVersion() + 1);
        userRepository.saveAndFlush(changed);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(versionSession))
                .andExpect(status().isUnauthorized());

        AuthUser disabledUser = createUser("VIEWER");
        MockHttpSession disabledSession = login(disabledUser, password);
        AuthUser disabled = userRepository.findById(disabledUser.getId()).orElseThrow();
        disabled.setEnabled(false);
        disabled.setAuthVersion(disabled.getAuthVersion() + 1);
        userRepository.saveAndFlush(disabled);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(disabledSession))
                .andExpect(status().isUnauthorized());

        AuthUser deletedUser = createUser("VIEWER");
        MockHttpSession deletedSession = login(deletedUser, password);
        userRepository.deleteById(deletedUser.getId());
        userRepository.flush();
        mockMvc.perform(get("/api/v1/metrics/catalog").session(deletedSession))
                .andExpect(status().isUnauthorized());
    }

    private AuthUser createUser(String roleCode) {
        String username = "task3-user-" + SEQUENCE.incrementAndGet();
        AuthRole role = roleRepository.findByCode(roleCode).orElseThrow();
        return createUser(role, username);
    }

    private AuthUser createUser(String roleCode, boolean mustChangePassword) {
        String username = "task3-user-" + SEQUENCE.incrementAndGet();
        AuthRole role = roleRepository.findByCode(roleCode).orElseThrow();
        return createUser(role, username, mustChangePassword);
    }

    private AuthUser createUser(AuthRole role) {
        String username = "task3-user-" + SEQUENCE.incrementAndGet();
        return createUser(role, username);
    }

    private AuthUser createUser(AuthRole role, String username) {
        return createUser(role, username, false);
    }

    private AuthUser createUser(AuthRole role, String username, boolean mustChangePassword) {
        Instant now = Instant.now();
        return userRepository.saveAndFlush(AuthUser.builder()
                .username(username)
                .displayName(username)
                .passwordHash(passwordEncoder.encode(password))
                .enabled(true)
                .mustChangePassword(mustChangePassword)
                .failedAttempts(0)
                .passwordChangedAt(now)
                .authVersion(0)
                .createdAt(now)
                .updatedAt(now)
                .roles(new LinkedHashSet<>(Set.of(role)))
                .build());
    }

    private AuthRole customRole(String permissionCode) {
        AuthRole role = AuthRole.builder()
                .code("TASK3_" + permissionCode + "_" + SEQUENCE.incrementAndGet())
                .name("Task3 " + permissionCode)
                .description("Task3 custom authority boundary")
                .systemRole(false)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .permissions(new LinkedHashSet<>(Set.of(
                        permissionRepository.findById(permissionCode).orElseThrow())))
                .build();
        return roleRepository.saveAndFlush(role);
    }

    private MockHttpSession login(AuthUser user, String rawPassword) throws Exception {
        return login(user, rawPassword, new MockHttpSession());
    }

    private StaleMockHttpSession loginWithStaleSession(AuthUser user, String rawPassword) throws Exception {
        StaleMockHttpSession session = login(user, rawPassword, new StaleMockHttpSession());
        session.markStale();
        return session;
    }

    private <T extends MockHttpSession> T login(AuthUser user, String rawPassword, T session) throws Exception {
        CsrfContext context = csrf(session);
        mockMvc.perform(post("/api/v1/auth/login").session(session)
                        .cookie(context.cookie()).header(context.headerName(), context.token())
                .contentType("application/x-www-form-urlencoded")
                .param("username", user.getUsername()).param("password", rawPassword))
                .andExpect(status().isOk());
        return session;
    }

    private CsrfContext csrf(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
        return new CsrfContext(data.path("token").asText(), data.path("headerName").asText(),
                result.getResponse().getCookie("XSRF-TOKEN"));
    }

    private record CsrfContext(String token, String headerName, Cookie cookie) {
    }

    private static RequestPostProcessor remote(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }

    private static final class StaleMockHttpSession extends MockHttpSession {
        private volatile boolean stale;

        void markStale() {
            stale = true;
        }

        @Override
        public long getLastAccessedTime() {
            return stale ? System.currentTimeMillis() - DurationHolder.IDLE_MILLIS : super.getLastAccessedTime();
        }
    }

    private static final class DurationHolder {
        private static final long IDLE_MILLIS = 31L * 60L * 1000L;
    }
}
