package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.SecurityAuditEvent;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.SecurityAuditEventRepository;
import com.observability.service.SettingsService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real Spring Security filter-chain coverage for the Task 2 authentication
 * boundary.  These tests deliberately use database users and form login;
 * {@code @WithMockUser} would not exercise the provider, CSRF repository,
 * failure counters, or session strategy.
 */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:task2-auth;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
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
@TestPropertySource(properties = "server.servlet.session.cookie.name=OBSSESSION")
class AuthenticationFlowIntegrationTest {

    private static final String BOOTSTRAP_USERNAME = "e2e-auth-admin-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthUserRepository userRepository;

    @Autowired
    private AuthRoleRepository roleRepository;

    @SpyBean
    private SecurityAuditEventRepository auditEventRepository;

    @SpyBean
    private SettingsService settingsService;

    @SpyBean
    private DatabaseUserDetailsService userDetailsService;

    @Autowired
    private ApplicationContext applicationContext;

    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private String defaultPassword;

    @DynamicPropertySource
    static void dynamicSecurityProperties(DynamicPropertyRegistry registry) {
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
    }

    @BeforeEach
    void keepTheBootstrapFixtureOutOfIndividualScenarios() {
        // The in-memory database is shared for this context, but every test
        // user is unique.  No production rows are deleted by test cleanup.
        defaultPassword = randomPassword();
        assertThat(userRepository.findByUsername(BOOTSTRAP_USERNAME)).isPresent();
    }

    @Test
    @DisplayName("anonymous protected API receives JSON 401 without business data")
    void anonymousProtectedApiIsRejected() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/sessions"))
                .andExpect(status().isUnauthorized())
                .andReturn();

        assertThat(result.getResponse().getContentType()).contains("application/json");
        JsonNode body = json(result);
        assertThat(body.path("code").asInt()).isEqualTo(401001);
        assertThat(body.path("data").isMissingNode() || body.path("data").isNull()).isTrue();
    }

    @Test
    @DisplayName("valid SPA CSRF and form login create a database-backed session")
    void validLoginReturnsUserSummaryWithoutSecrets() throws Exception {
        String password = defaultPassword;
        AuthUser user = createUser(false, "VIEWER", password, 0, null);
        MockHttpSession session = new MockHttpSession();

        MvcResult login = login(user.getUsername(), password, session);

        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = json(login);
        assertThat(body.path("data").path("username").asText()).isEqualTo(user.getUsername());
        assertThat(body.path("data").path("displayName").asText()).isEqualTo(user.getDisplayName());
        assertThat(body.path("data").path("mustChangePassword").asBoolean()).isFalse();
        assertThat(body.path("data").path("permissions").isArray()).isTrue();
        assertThat(login.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(login.getResponse().getContentAsString())
                .doesNotContain("passwordHash", user.getPasswordHash(), "OBSSESSION", "XSRF-TOKEN");
    }

    @Test
    @DisplayName("/auth/me projects the authoritative AI flag to VIEWER without opening settings read")
    void meProjectsAuthoritativeFeatureFlagWithoutSettingsPermission() throws Exception {
        boolean previous = settingsService.isAiInsightsEnabled();
        settingsService.setAiInsightsEnabled(false);
        var previousDisplayOptions = settingsService.getDisplayOptions();
        settingsService.updateDisplayOptions(java.util.Map.of("showDiagnostics", true));
        try {
            AuthUser viewer = createUser(false, "VIEWER", defaultPassword, 0, null);
            MockHttpSession session = new MockHttpSession();
            login(viewer.getUsername(), defaultPassword, session);

            MvcResult result = mockMvc.perform(get("/api/v1/auth/me").session(session))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode flags = json(result).path("data").path("featureFlags");
            assertThat(flags.path("aiInsights").isBoolean()).isTrue();
            assertThat(flags.path("aiInsights").asBoolean()).isFalse();
            assertThat(flags.path("showDiagnostics").asBoolean()).isTrue();
            mockMvc.perform(get("/api/v1/settings").session(session))
                    .andExpect(status().isForbidden());
        } finally {
            settingsService.setAiInsightsEnabled(previous);
            settingsService.updateDisplayOptions(previousDisplayOptions);
        }
    }

    @Test
    @DisplayName("login state and session fail closed when the success audit transaction fails")
    void loginAuditFailureRollsBackAndInvalidatesCurrentSession() throws Exception {
        Instant previousLogin = Instant.now().minusSeconds(120);
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 2, null);
        user.setLastLoginAt(previousLogin);
        user = userRepository.saveAndFlush(user);
        long auditCountBefore = auditEventRepository.count();
        doThrow(new DataIntegrityViolationException("audit unavailable"))
                .when(auditEventRepository)
                .save(argThat(event -> "LOGIN_SUCCESS".equals(event.getAction())));

        MockHttpSession session = new MockHttpSession();
        MvcResult failed = login(user.getUsername(), defaultPassword, session);

        assertThat(failed.getResponse().getStatus()).isEqualTo(500);
        assertThat(failed.getResponse().getContentAsString())
                .doesNotContain(defaultPassword, user.getPasswordHash(), "session", "csrf");
        AuthUser rolledBack = userRepository.findById(user.getId()).orElseThrow();
        assertThat(rolledBack.getFailedAttempts()).isEqualTo(2);
        assertThat(Duration.between(previousLogin, rolledBack.getLastLoginAt()).abs())
                .isLessThan(Duration.ofMillis(1));
        assertThat(auditEventRepository.count()).isEqualTo(auditCountBefore);
        mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("unknown and bad-password login failures are externally indistinguishable")
    void loginFailureDoesNotEnumerateUsers() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);

        MvcResult badPassword = login(user.getUsername(), randomPassword(), new MockHttpSession());
        MvcResult unknown = login("e2e-auth-unknown", defaultPassword, new MockHttpSession());

        assertThat(badPassword.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknown.getResponse().getStatus()).isEqualTo(401);
        JsonNode badBody = json(badPassword);
        JsonNode unknownBody = json(unknown);
        assertThat(badBody.path("code").asInt()).isEqualTo(401002);
        assertThat(unknownBody.path("code").asInt()).isEqualTo(401002);
        assertThat(badBody.path("message").asText()).isEqualTo(unknownBody.path("message").asText());
        assertThat(badPassword.getResponse().getContentAsString())
                .doesNotContain("unknown", "locked", user.getUsername());
        assertThat(unknown.getResponse().getContentAsString()).doesNotContain("unknown", "locked");
    }

    @Test
    @DisplayName("登录副作用不改 JPA version，因此不会让管理台读到假过期版本")
    void loginSideEffectsLeaveTheOptimisticLockVersionAlone() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        long versionBefore = userRepository.findById(user.getId()).orElseThrow().getVersion();

        login(user.getUsername(), defaultPassword, new MockHttpSession());
        login(user.getUsername(), randomPassword(), new MockHttpSession());

        AuthUser after = userRepository.findById(user.getId()).orElseThrow();
        // 管理员在列表里读到的 version 是登录之前就取的那份：登录流量若刷 version，
        // 他下一次 PATCH 就会撞上 409（AUTH-D-067）。
        assertThat(after.getVersion()).isEqualTo(versionBefore);
        assertThat(after.getLastLoginAt()).isNotNull();
        assertThat(after.getFailedAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("锁过期后的下一次失败从新计数开始，而不是被残留计数立刻再锁上")
    void anExpiredLockResetsBeforeCounting() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword,
                SecuritySessionService.MAX_FAILED_ATTEMPTS,
                Instant.now().minus(Duration.ofMinutes(1)));

        login(user.getUsername(), randomPassword(), new MockHttpSession());

        AuthUser after = userRepository.findById(user.getId()).orElseThrow();
        assertThat(after.getLockedUntil()).isNull();
        assertThat(after.getFailedAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("一次失败的登录只读一次用户表（AUTH-D-066）")
    void failedLoginReadsTheUserStoreOnce() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);

        // ProviderManager 在拿到 BadCredentials 后会继续问下一个 provider。Spring Security 还会
        // 依据 UserDetailsService bean 自动再装一个 DaoAuthenticationProvider，于是这条链上每次
        // 失败登录都读两遍用户表、做两遍 BCrypt——恰好打在攻击者最能加压的路径上。
        login(user.getUsername(), randomPassword(), new MockHttpSession());

        verify(userDetailsService, times(1)).loadUserByUsername(user.getUsername());
    }

    @Test
    @DisplayName("login without or with a wrong CSRF token is rejected before authentication")
    void loginRequiresValidCsrf() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession session = new MockHttpSession();
        CsrfContext csrf = csrf(session);

        MvcResult missing = mockMvc.perform(post("/api/v1/auth/login")
                        .session(session)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", user.getUsername())
                        .param("password", defaultPassword))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(json(missing).path("code").asInt()).isEqualTo(403002);

        MvcResult wrong = mockMvc.perform(post("/api/v1/auth/login")
                        .session(session)
                        .cookie(csrf.cookie())
                        .header(csrf.headerName(), "wrong-token")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", user.getUsername())
                        .param("password", defaultPassword))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(json(wrong).path("code").asInt()).isEqualTo(403002);
        assertThat(userRepository.findById(user.getId()).orElseThrow().getFailedAttempts()).isZero();
    }

    @Test
    @DisplayName("successful login changes the pre-authentication session id")
    void sessionFixationIsPrevented() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession session = new MockHttpSession();
        String before = session.getId();

        MvcResult login = login(user.getUsername(), defaultPassword, session);

        String after = login.getRequest().getSession(false).getId();
        assertThat(after).isNotEqualTo(before);
    }

    @Test
    @DisplayName("the fifth failure and later attempts report the lock without identity or lock duration")
    void repeatedFailuresLockAccount() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession session = new MockHttpSession();
        for (int attempt = 0; attempt < 5; attempt++) {
            MvcResult failed = login(user.getUsername(), randomPassword(), session);
            assertThat(failed.getResponse().getStatus()).isEqualTo(401);
            assertThat(json(failed).path("code").asInt()).isEqualTo(attempt < 4 ? 401002 : 401003);
        }

        AuthUser locked = userRepository.findById(user.getId()).orElseThrow();
        assertThat(locked.getFailedAttempts()).isGreaterThanOrEqualTo(5);
        assertThat(locked.getLockedUntil()).isAfter(Instant.now());

        MvcResult correctWhileLocked = login(user.getUsername(), defaultPassword, new MockHttpSession());
        assertThat(correctWhileLocked.getResponse().getStatus()).isEqualTo(401);
        assertThat(json(correctWhileLocked).path("code").asInt()).isEqualTo(401003);
        assertThat(correctWhileLocked.getResponse().getContentAsString())
                .doesNotContain("locked", "15", user.getUsername());
    }

    @Test
    @DisplayName("a successful login after lock expiry clears failures and writes non-secret audit")
    void expiredLockCanLoginAndResetsFailureState() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 4, Instant.now().minusSeconds(1));

        MvcResult login = login(user.getUsername(), defaultPassword, new MockHttpSession());

        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        AuthUser refreshed = userRepository.findById(user.getId()).orElseThrow();
        assertThat(refreshed.getFailedAttempts()).isZero();
        assertThat(refreshed.getLockedUntil()).isNull();
        assertThat(refreshed.getLastLoginAt()).isNotNull();
        SecurityAuditEvent loginAudit = auditEventRepository.findAll().stream()
                .filter(event -> "LOGIN_SUCCESS".equals(event.getAction()))
                .filter(event -> user.getUsername().equals(event.getActorUsername()))
                .findFirst()
                .orElseThrow();
        assertThat(loginAudit.getActorUserId()).isEqualTo(user.getId());
    }

    @Test
    @DisplayName("me returns only the approved user projection")
    void meDoesNotExposeHashOrSessionSecrets() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession session = new MockHttpSession();
        login(user.getUsername(), defaultPassword, session);

        MvcResult result = mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        JsonNode data = json(result).path("data");
        assertThat(data.path("id").asLong()).isEqualTo(user.getId());
        assertThat(data.path("username").asText()).isEqualTo(user.getUsername());
        assertThat(data.path("roles").isArray()).isTrue();
        assertThat(data.path("permissions").isArray()).isTrue();
        assertThat(body).doesNotContain("passwordHash", "password_hash", user.getPasswordHash(), "sessionId", "csrf");
    }

    @Test
    @DisplayName("must-change-password users can only use auth recovery endpoints")
    void mustChangePasswordIsServerSideGate() throws Exception {
        AuthUser user = createUser(true, "VIEWER", defaultPassword, 0, null);
        MockHttpSession session = new MockHttpSession();
        MvcResult login = login(user.getUsername(), defaultPassword, session);
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(login).path("data").path("mustChangePassword").asBoolean()).isTrue();

        mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk());
        MvcResult denied = mockMvc.perform(get("/api/v1/sessions").session(session))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(json(denied).path("code").asInt()).isEqualTo(403001);
    }

    @Test
    @DisplayName("successful password change invalidates every session after commit")
    void passwordChangeInvalidatesAllSessions() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession first = new MockHttpSession();
        MockHttpSession second = new MockHttpSession();
        login(user.getUsername(), defaultPassword, first);
        login(user.getUsername(), defaultPassword, second);
        long oldVersion = userRepository.findById(user.getId()).orElseThrow().getAuthVersion();
        CsrfContext csrf = csrf(first);
        String newPassword = randomPassword();

        MvcResult changed = mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(first)
                        .cookie(csrf.cookie())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "oldPassword", defaultPassword,
                                "newPassword", newPassword))))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json(changed).path("code").asInt()).isZero();

        MvcResult expiredCurrentSession = mockMvc.perform(get("/api/v1/auth/me")
                        .session(first)
                        .cookie(new Cookie("OBSSESSION", first.getId())))
                .andExpect(status().isUnauthorized())
                .andReturn();
        assertThat(expiredCurrentSession.getResponse().getHeaders("Set-Cookie"))
                .anyMatch(cookie -> cookie.startsWith("OBSSESSION=") && cookie.contains("Max-Age=0"));
        mockMvc.perform(get("/api/v1/auth/me").session(second)).andExpect(status().isUnauthorized());
        AuthUser refreshed = userRepository.findById(user.getId()).orElseThrow();
        assertThat(refreshed.isMustChangePassword()).isFalse();
        assertThat(refreshed.getAuthVersion()).isGreaterThan(oldVersion);
        assertThat(refreshed.getPasswordHash()).isNotEqualTo(defaultPassword).startsWith("{bcrypt}");
    }

    @Test
    @DisplayName("an authenticated business write without CSRF is rejected before the service runs")
    void authenticatedBusinessWriteRequiresCsrfBeforeServiceExecution() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession session = new MockHttpSession();
        login(user.getUsername(), defaultPassword, session);
        boolean before = settingsService.isRedactUserData();

        mockMvc.perform(patch("/api/v1/settings")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("redactUserData", !before))))
                .andExpect(status().isForbidden());

        assertThat(settingsService.isRedactUserData()).isEqualTo(before);
        verify(settingsService, never()).setRedactUserData(anyBoolean());
    }

    @Test
    @DisplayName("password change rejects wrong old, weak new, and same-password requests without mutating state")
    void invalidPasswordChangeDoesNotMutatePasswordOrSession() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession session = new MockHttpSession();
        login(user.getUsername(), defaultPassword, session);
        String originalHash = userRepository.findById(user.getId()).orElseThrow().getPasswordHash();

        for (Map<String, String> request : List.of(
                Map.of("oldPassword", randomPassword(), "newPassword", randomPassword()),
                Map.of("oldPassword", defaultPassword, "newPassword", randomWeakPassword()),
                Map.of("oldPassword", defaultPassword, "newPassword", defaultPassword))) {
            CsrfContext csrf = csrf(session);
            MvcResult result = mockMvc.perform(post("/api/v1/auth/change-password")
                            .session(session)
                            .cookie(csrf.cookie())
                            .header(csrf.headerName(), csrf.token())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest())
                    .andReturn();
            assertThat(json(result).path("code").asInt()).isEqualTo(400001);
            assertThat(userRepository.findById(user.getId()).orElseThrow().getPasswordHash())
                    .isEqualTo(originalHash);
            mockMvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("logout is POST-only and requires CSRF")
    void logoutIsPostOnlyAndCsrfProtected() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession session = new MockHttpSession();
        login(user.getUsername(), defaultPassword, session);

        mockMvc.perform(get("/api/v1/auth/logout").session(session))
                .andExpect(status().isMethodNotAllowed());
        MvcResult missing = mockMvc.perform(post("/api/v1/auth/logout").session(session))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(json(missing).path("code").asInt()).isEqualTo(403002);

        CsrfContext csrf = csrf(session);
        mockMvc.perform(post("/api/v1/auth/logout")
                        .session(session)
                        .cookie(csrf.cookie())
                        .header(csrf.headerName(), csrf.token()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/logout")
                        .session(session)
                        .cookie(csrf.cookie())
                        .header(csrf.headerName(), csrf.token()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("CSRF double-submit rejects an unpaired token and a cookie/header mismatch")
    void csrfDoubleSubmitRejectsUnpairedOrMismatchedValues() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        MockHttpSession first = new MockHttpSession();
        MockHttpSession second = new MockHttpSession();
        CsrfContext firstCsrf = csrf(first);
        login(user.getUsername(), defaultPassword, first);
        CsrfContext secondCsrf = csrf(second);
        login(user.getUsername(), defaultPassword, second);

        mockMvc.perform(post("/api/v1/auth/logout")
                        .session(second)
                        .header(firstCsrf.headerName(), firstCsrf.token()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/logout")
                        .session(second)
                        .cookie(secondCsrf.cookie())
                        .header(secondCsrf.headerName(), firstCsrf.token()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/auth/me").session(second)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("the fourth login expires only the oldest of three sessions")
    void maximumThreeSessionsExpireOldest() throws Exception {
        AuthUser user = createUser(false, "VIEWER", defaultPassword, 0, null);
        List<MockHttpSession> sessions = List.of(
                new MockHttpSession(), new MockHttpSession(), new MockHttpSession(), new MockHttpSession());
        for (MockHttpSession session : sessions) {
            assertThat(login(user.getUsername(), defaultPassword, session).getResponse().getStatus()).isEqualTo(200);
        }

        mockMvc.perform(get("/api/v1/auth/me").session(sessions.get(0)))
                .andExpect(status().isUnauthorized());
        for (int i = 1; i < sessions.size(); i++) {
            mockMvc.perform(get("/api/v1/auth/me").session(sessions.get(i)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("database UserDetailsService replaces Spring Boot generated default credentials")
    void noGeneratedDefaultUserDetailsServiceExists() {
        Map<String, UserDetailsService> services = applicationContext.getBeansOfType(UserDetailsService.class);
        assertThat(services).isNotEmpty();
        assertThat(services.values()).anyMatch(service ->
                service.getClass().getName().contains("DatabaseUserDetailsService"));
        assertThat(services.values()).noneMatch(InMemoryUserDetailsManager.class::isInstance);
    }

    @Test
    @DisplayName("the lockout transition emits a lock response and its own audit event")
    void lockoutTransitionIsAuditedAsItsOwnEvent() {
        String password = randomPassword();
        AuthUser user = createUser(false, "VIEWER", password,
                SecuritySessionService.MAX_FAILED_ATTEMPTS - 1, null);
        MockHttpSession session = new MockHttpSession();

        List<SecurityAuditEvent> locked = attemptLoginAndFindAudit(user, password + "-wrong", session);

        assertThat(userRepository.findById(user.getId()).orElseThrow().getLockedUntil()).isNotNull();
        assertThat(locked).hasSize(1);
        assertThat(locked.get(0).getOutcome()).isEqualTo("DENIED");
        // 41 §11 要求审计带来源 IP 与请求关联 ID；这里同时验证可信代理缺省时回落 socket peer。
        assertThat(locked.get(0).getRequestId()).isNotBlank();
        assertThat(locked.get(0).getClientIp()).isNotBlank();
    }

    private List<SecurityAuditEvent> attemptLoginAndFindAudit(AuthUser user, String submittedPassword,
                                                             MockHttpSession session) {
        try {
            MvcResult result = login(user.getUsername(), submittedPassword, session);
            assertThat(result.getResponse().getStatus()).isEqualTo(401);
            assertThat(json(result).path("code").asInt()).isEqualTo(401003);
        } catch (Exception failure) {
            throw new AssertionError("the account lock response was expected", failure);
        }
        return auditEventRepository.findAll().stream()
                .filter(event -> "LOGIN_LOCKED".equals(event.getAction()))
                .filter(event -> String.valueOf(user.getId()).equals(event.getTargetId()))
                .toList();
    }

    @Test
    @DisplayName("logout is audited (总体方案 §11 注销)")
    void logoutIsAudited() throws Exception {
        String password = randomPassword();
        AuthUser user = createUser(false, "VIEWER", password, 0, null);
        MockHttpSession session = new MockHttpSession();
        login(user.getUsername(), password, session);
        CsrfContext csrf = csrf(session);

        mockMvc.perform(post("/api/v1/auth/logout").session(session)
                        .cookie(csrf.cookie()).header(csrf.headerName(), csrf.token()))
                .andExpect(status().isOk());

        assertThat(auditEventRepository.findAll().stream()
                .filter(event -> "LOGOUT".equals(event.getAction()))
                .anyMatch(event -> user.getId().equals(event.getActorUserId()))).isTrue();
    }

    @Test
    @DisplayName("an unauthorized write returns 403 and leaves a retrievable denial summary")
    void deniedWriteIsAuditedWithActorAndPath() throws Exception {
        String password = randomPassword();
        AuthUser viewer = createUser(false, "VIEWER", password, 0, null);
        MockHttpSession session = new MockHttpSession();
        login(viewer.getUsername(), password, session);
        CsrfContext csrf = csrf(session);

        mockMvc.perform(patch("/api/v1/settings").session(session)
                        .cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"aiInsightsEnabled\":false}"))
                .andExpect(status().isForbidden());

        List<SecurityAuditEvent> denials = auditEventRepository.findAll().stream()
                .filter(event -> "ACCESS_DENIED".equals(event.getAction()))
                .filter(event -> viewer.getId().equals(event.getActorUserId()))
                .toList();
        assertThat(denials).hasSize(1);
        assertThat(denials.get(0).getTargetType()).isEqualTo("REQUEST");
        assertThat(denials.get(0).getTargetId()).isEqualTo("/api/v1/settings");
        assertThat(denials.get(0).getOutcome()).isEqualTo("DENIED");
    }

    private AuthUser createUser(boolean mustChangePassword, String roleCode, String password,
                                int failedAttempts, Instant lockedUntil) {
        String username = "e2e-auth-user-" + SEQUENCE.incrementAndGet();
        AuthRole role = roleRepository.findByCode(roleCode).orElseThrow();
        Instant now = Instant.now();
        AuthUser user = AuthUser.builder()
                .username(username)
                .displayName("Test " + username)
                .passwordHash(passwordEncoder.encode(password))
                .enabled(true)
                .mustChangePassword(mustChangePassword)
                .failedAttempts(failedAttempts)
                .lockedUntil(lockedUntil)
                .passwordChangedAt(now)
                .authVersion(0)
                .createdAt(now)
                .updatedAt(now)
                .roles(new LinkedHashSet<>(Set.of(role)))
                .build();
        return userRepository.saveAndFlush(user);
    }

    private MvcResult login(String username, String password, MockHttpSession session) throws Exception {
        CsrfContext csrf = csrf(session);
        return mockMvc.perform(post("/api/v1/auth/login")
                        .session(session)
                        .cookie(csrf.cookie())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", username)
                        .param("password", password))
                .andReturn();
    }

    private CsrfContext csrf(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json(result).path("data");
        String token = data.path("token").asText();
        String headerName = data.path("headerName").asText();
        Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
        assertThat(token).isNotBlank();
        assertThat(headerName).isEqualTo("X-XSRF-TOKEN");
        assertThat(cookie).isNotNull();
        return new CsrfContext(token, headerName, cookie);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private record CsrfContext(String token, String headerName, Cookie cookie) {
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }

    private static String randomWeakPassword() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 7);
    }
}
