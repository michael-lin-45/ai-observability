package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.SecurityAuditEventRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full filter-chain contract for Task 4.  The tests deliberately use real
 * H2 entities, form login, CSRF and the production service transaction.
 */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:task4-admin;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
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
class SecurityAdminApiIntegrationTest {

    private static final String BOOTSTRAP_USERNAME = "task4-bootstrap-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = randomPassword();
    private static final String TEST_PASSWORD = randomPassword();
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthUserRepository userRepository;

    @Autowired
    private AuthRoleRepository roleRepository;

    @Autowired
    private AuthPermissionRepository permissionRepository;

    @Autowired
    private SecurityAuditEventRepository auditRepository;

    @Autowired
    private UserAdminService userAdminService;

    @Autowired
    private RoleAdminService roleAdminService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    @DynamicPropertySource
    static void securityProperties(DynamicPropertyRegistry registry) {
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
    }

    @BeforeEach
    void verifyBootstrap() {
        assertThat(userRepository.findByUsername(BOOTSTRAP_USERNAME)).isPresent();
    }

    @Test
    void superAdminCanCreateNormalizedUserAndResponseRedactsSecurityState() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        String rawPassword = randomPassword();

        MvcResult result = mockMvc.perform(post("/api/v1/security/users")
                        .session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "  New.User_" + SEQUENCE.incrementAndGet() + "  ",
                                "displayName", "New User",
                                "password", rawPassword,
                                "roles", Set.of("VIEWER")))))
                .andExpect(status().isOk()).andReturn();

        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
        assertThat(data.path("username").asText()).startsWith("new.user_");
        assertThat(data.path("mustChangePassword").asBoolean()).isTrue();
        assertThat(data.has("passwordHash")).isFalse();
        assertThat(data.has("failedAttempts")).isFalse();
        assertThat(data.has("lockedUntil")).isFalse();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(rawPassword);
    }

    @Test
    void duplicateNormalizedUsernameAndInvalidInputAreAtomic() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        String username = "same.user." + SEQUENCE.incrementAndGet();
        String rawPassword = randomPassword();
        createUserViaApi(session, username, rawPassword, "VIEWER");
        long before = userRepository.count();

        mockMvc.perform(post("/api/v1/security/users").session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", " " + username.toUpperCase() + " ",
                                "displayName", "Duplicate",
                                "password", rawPassword,
                                "roles", Set.of("VIEWER")))))
                .andExpect(status().isConflict());
        assertThat(userRepository.count()).isEqualTo(before);

        mockMvc.perform(post("/api/v1/security/users").session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "bad user",
                                "displayName", "Invalid",
                                "password", "weak",
                                "roles", Set.of("NO_SUCH_ROLE")))))
                .andExpect(status().isBadRequest());
        assertThat(userRepository.count()).isEqualTo(before);
    }

    @Test
    void userListSupportsFilterAndPageAndNeverExposesPasswordOrLockInternals() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        String username = "filter.user." + SEQUENCE.incrementAndGet();
        createUserViaApi(session, username, randomPassword(), "VIEWER");

        MvcResult result = mockMvc.perform(get("/api/v1/security/users")
                        .param("username", username.toUpperCase())
                        .param("enabled", "true")
                        .param("page", "0")
                        .param("size", "5")
                        .session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
        assertThat(data.path("totalElements").asLong()).isEqualTo(1);
        assertThat(data.path("content").get(0).path("username").asText()).isEqualTo(username);
        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain("passwordHash", "failedAttempts", "lockedUntil", "OBSSESSION");
    }

    @Test
    void userLifecycleIncrementsAuthVersionAndInvalidatesTargetSessionAfterCommit() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        AuthUser target = createUser("VIEWER", false);
        MockHttpSession adminSession = login(admin, password());
        MockHttpSession targetSession = login(target, password());
        AuthUser currentTarget = userRepository.findById(target.getId()).orElseThrow();
        long oldVersion = currentTarget.getAuthVersion();
        long oldAuditCount = auditRepository.count();

        mockMvc.perform(patch("/api/v1/security/users/{id}", target.getId())
                        .session(adminSession).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "displayName", "Disabled target",
                                "enabled", false,
                                "version", currentTarget.getVersion()))))
                .andExpect(status().isOk());

        AuthUser disabled = userRepository.findById(target.getId()).orElseThrow();
        assertThat(disabled.isEnabled()).isFalse();
        assertThat(disabled.getAuthVersion()).isEqualTo(oldVersion + 1);
        assertThat(auditRepository.count()).isGreaterThan(oldAuditCount);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(targetSession))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void selfDisableAndSelfResetAreRejectedAndLastSuperAdminCannotBeDisabled() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession adminSession = login(admin, password());
        AuthUser fresh = userRepository.findById(admin.getId()).orElseThrow();

        mockMvc.perform(patch("/api/v1/security/users/{id}", admin.getId())
                        .session(adminSession).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "enabled", false, "version", fresh.getVersion()))))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/security/users/{id}/reset-password", admin.getId())
                        .session(adminSession).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "temporaryPassword", randomPassword(),
                                "version", fresh.getVersion()))))
                .andExpect(status().isConflict());

        disableOtherSuperAdmins(admin.getId());
        AuthUser only = userRepository.findById(admin.getId()).orElseThrow();
        mockMvc.perform(patch("/api/v1/security/users/{id}", admin.getId())
                        .session(adminSession).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "enabled", false, "version", only.getVersion()))))
                .andExpect(status().isConflict());
        assertThat(userRepository.findById(admin.getId()).orElseThrow().isEnabled()).isTrue();
    }

    @Test
    void selfRoleReplacementCannotRemoveOwnAdministrativeAbility() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        AuthUser current = userRepository.findById(admin.getId()).orElseThrow();

        mockMvc.perform(put("/api/v1/security/users/{id}/roles", admin.getId())
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "roleCodes", List.of("VIEWER"), "version", current.getVersion()))))
                .andExpect(status().isConflict());
        assertThat(userRepository.findById(admin.getId()).orElseThrow().getRoles())
                .extracting("code").containsExactly("SUPER_ADMIN");
    }

    @Test
    void administratorMayChangeTheOtherOfTwoAdminsButTheLastAdminCannotBeRemoved() throws Exception {
        AuthUser actor = createUser("SUPER_ADMIN", false);
        AuthUser target = createUser("SUPER_ADMIN", false);
        disableOtherSuperAdmins(Set.of(actor.getId(), target.getId()));
        MockHttpSession session = login(actor, password());
        AuthUser currentTarget = userRepository.findById(target.getId()).orElseThrow();

        mockMvc.perform(patch("/api/v1/security/users/{id}", target.getId())
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "enabled", false, "version", currentTarget.getVersion()))))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(actor.getId()).orElseThrow().isEnabled()).isTrue();
        assertThat(userRepository.findById(target.getId()).orElseThrow().isEnabled()).isFalse();
    }

    @Test
    void concurrentCrossDisableAttemptsCannotBothSucceedAndCannotLeaveZeroAdmins() throws Exception {
        AuthUser first = createUser("SUPER_ADMIN", false);
        AuthUser second = createUser("SUPER_ADMIN", false);
        disableOtherSuperAdmins(Set.of(first.getId(), second.getId()));
        AuthUser firstFresh = userRepository.findById(first.getId()).orElseThrow();
        AuthUser secondFresh = userRepository.findById(second.getId()).orElseThrow();
        CurrentUserPrincipal firstActor = CurrentUserPrincipal.from(firstFresh);
        CurrentUserPrincipal secondActor = CurrentUserPrincipal.from(secondFresh);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ConcurrentOutcome> firstResult = executor.submit(() -> concurrentUpdate(
                    ready, start, firstActor, second.getId(), secondFresh.getVersion()));
            Future<ConcurrentOutcome> secondResult = executor.submit(() -> concurrentUpdate(
                    ready, start, secondActor, first.getId(), firstFresh.getVersion()));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            ConcurrentOutcome firstOutcome = awaitOutcome(firstResult);
            ConcurrentOutcome secondOutcome = awaitOutcome(secondResult);
            assertThat(List.of(firstOutcome.success(), secondOutcome.success()).stream()
                    .filter(Boolean.TRUE::equals).count()).isEqualTo(1);
            ConcurrentOutcome conflict = firstOutcome.success() ? secondOutcome : firstOutcome;
            assertThat(conflict.httpStatus()).isEqualTo(409);
            assertThat(conflict.message()).isIn("LAST_SUPER_ADMIN_REQUIRED", "SECURITY_VERSION_CONFLICT");
            long enabledAdmins = userRepository.findAll().stream()
                    .filter(AuthUser::isEnabled)
                    .filter(user -> user.getRoles().stream().anyMatch(role -> "SUPER_ADMIN".equals(role.getCode())))
                    .count();
            assertThat(enabledAdmins).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentRoleReplacementAndDisableUseTheSameAdminLockOrder() throws Exception {
        AuthUser first = createUser("SUPER_ADMIN", false);
        AuthUser second = createUser("SUPER_ADMIN", false);
        disableOtherSuperAdmins(Set.of(first.getId(), second.getId()));
        AuthUser firstFresh = userRepository.findById(first.getId()).orElseThrow();
        AuthUser secondFresh = userRepository.findById(second.getId()).orElseThrow();
        CurrentUserPrincipal firstActor = CurrentUserPrincipal.from(firstFresh);
        CurrentUserPrincipal secondActor = CurrentUserPrincipal.from(secondFresh);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ConcurrentOutcome> replacement = executor.submit(() -> concurrentRoleReplace(
                    ready, start, firstActor, second.getId(), secondFresh.getVersion()));
            Future<ConcurrentOutcome> disable = executor.submit(() -> concurrentUpdate(
                    ready, start, secondActor, first.getId(), firstFresh.getVersion()));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            ConcurrentOutcome replacementOutcome = awaitOutcome(replacement);
            ConcurrentOutcome disableOutcome = awaitOutcome(disable);
            assertThat(List.of(replacementOutcome.success(), disableOutcome.success()).stream()
                    .filter(Boolean.TRUE::equals).count()).isEqualTo(1);
            ConcurrentOutcome conflict = replacementOutcome.success() ? disableOutcome : replacementOutcome;
            assertThat(conflict.httpStatus()).isEqualTo(409);
            assertThat(conflict.message()).isIn("LAST_SUPER_ADMIN_REQUIRED", "SECURITY_VERSION_CONFLICT");
            long enabledAdmins = userRepository.findAll().stream()
                    .filter(AuthUser::isEnabled)
                    .filter(user -> user.getRoles().stream().anyMatch(role -> "SUPER_ADMIN".equals(role.getCode())))
                    .count();
            assertThat(enabledAdmins).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void builtInRolePermissionsCannotExpandOrShrinkAndDoNotMutateSecurityState() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession adminSession = login(admin, password());
        for (String roleCode : List.of("VIEWER", "OPERATOR", "AUDITOR")) {
            AuthRole role = roleRepository.findByCode(roleCode).orElseThrow();
            AuthUser assigned = createUser(roleCode, false);
            MockHttpSession assignedSession = login(assigned, password());
            AuthRole beforeRole = roleRepository.findById(role.getId()).orElseThrow();
            long beforeVersion = beforeRole.getVersion();
            Set<String> beforePermissions = beforeRole.getPermissions().stream().map(com.observability.model.AuthPermission::getCode)
                    .collect(java.util.stream.Collectors.toSet());
            long beforeAuthVersion = userRepository.findById(assigned.getId()).orElseThrow().getAuthVersion();
            long beforeAudit = auditRepository.count();
            List<String> expanded = new java.util.ArrayList<>(beforePermissions);
            expanded.add("OBS_USER_READ");

            mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", role.getId())
                            .session(adminSession).with(csrf()).contentType("application/json")
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "permissionCodes", expanded, "version", beforeVersion))))
                    .andExpect(status().isConflict());
            AuthRole afterExpand = roleRepository.findById(role.getId()).orElseThrow();
            assertThat(afterExpand.getVersion()).isEqualTo(beforeVersion);
            assertThat(afterExpand.getPermissions().stream().map(com.observability.model.AuthPermission::getCode)
                    .collect(java.util.stream.Collectors.toSet())).isEqualTo(beforePermissions);
            assertThat(userRepository.findById(assigned.getId()).orElseThrow().getAuthVersion())
                    .isEqualTo(beforeAuthVersion);
            assertThat(auditRepository.count()).isEqualTo(beforeAudit);
            mockMvc.perform(get("/api/v1/metrics/catalog").session(assignedSession))
                    .andExpect(status().isOk());

            mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", role.getId())
                            .session(adminSession).with(csrf()).contentType("application/json")
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "permissionCodes", List.of("OBS_DASHBOARD_READ"),
                                    "version", beforeVersion))))
                    .andExpect(status().isConflict());
            assertThat(roleRepository.findById(role.getId()).orElseThrow().getVersion()).isEqualTo(beforeVersion);
            assertThat(auditRepository.count()).isEqualTo(beforeAudit);
        }
    }

    @Test
    void userAndRoleListDtosExposeOnlyNonSensitiveLockAndReferenceCounts() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        AuthUser locked = createUser("VIEWER", false);
        locked.setFailedAttempts(4);
        locked.setLockedUntil(Instant.now().plusSeconds(600));
        userRepository.saveAndFlush(locked);

        MvcResult users = mockMvc.perform(get("/api/v1/security/users")
                        .param("username", locked.getUsername().toUpperCase())
                        .param("enabled", "true").param("page", "0").param("size", "1")
                        .session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode userData = objectMapper.readTree(users.getResponse().getContentAsString()).path("data");
        JsonNode user = userData.path("content").get(0);
        assertThat(user.path("locked").asBoolean()).isTrue();
        assertThat(user.has("failedAttempts")).isFalse();
        assertThat(user.has("lockedUntil")).isFalse();

        String roleCode = "CUSTOM_COUNT_ROLE_" + SEQUENCE.incrementAndGet();
        long roleId = createRoleViaApi(session, roleCode, List.of("OBS_METRICS_READ"));
        AuthUser roleUser = createUser(roleCode, false);
        MvcResult roles = mockMvc.perform(get("/api/v1/security/roles")
                        .param("code", roleCode.toLowerCase()).param("page", "0").param("size", "1")
                        .session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode role = objectMapper.readTree(roles.getResponse().getContentAsString()).path("data").path("content").get(0);
        assertThat(role.path("id").asLong()).isEqualTo(roleId);
        assertThat(role.path("userCount").asLong()).isEqualTo(1);
        assertThat(role.path("permissionCount").asInt()).isEqualTo(1);
        assertThat(roleUser.getRoles()).extracting("code").containsExactly(roleCode);

        AuthUser expiredLock = createUser("VIEWER", false);
        expiredLock.setFailedAttempts(4);
        expiredLock.setLockedUntil(Instant.now().minusSeconds(5));
        userRepository.saveAndFlush(expiredLock);
        MvcResult expiredUsers = mockMvc.perform(get("/api/v1/security/users")
                        .param("username", expiredLock.getUsername())
                        .param("page", "0").param("size", "1").session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode expiredUser = objectMapper.readTree(expiredUsers.getResponse().getContentAsString())
                .path("data").path("content").get(0);
        assertThat(expiredUser.path("locked").asBoolean()).isFalse();

        String pagePrefix = "CUSTOM_PAGE_" + SEQUENCE.incrementAndGet();
        createRoleViaApi(session, pagePrefix + "_A", List.of("OBS_METRICS_READ"));
        createRoleViaApi(session, pagePrefix + "_B", List.of("OBS_METRICS_READ"));
        createRoleViaApi(session, pagePrefix + "_C", List.of("OBS_METRICS_READ"));
        JsonNode pageZero = objectMapper.readTree(mockMvc.perform(get("/api/v1/security/roles")
                        .param("code", pagePrefix.toLowerCase()).param("page", "0").param("size", "2")
                        .session(session)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString()).path("data");
        JsonNode pageOne = objectMapper.readTree(mockMvc.perform(get("/api/v1/security/roles")
                        .param("code", pagePrefix.toLowerCase()).param("page", "1").param("size", "2")
                        .session(session)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString()).path("data");
        assertThat(pageZero.path("totalElements").asLong()).isEqualTo(3);
        assertThat(pageZero.path("content")).hasSize(2);
        assertThat(pageOne.path("content")).hasSize(1);
        assertThat(List.of(pageZero.path("content").get(0).path("code").asText(),
                        pageZero.path("content").get(1).path("code").asText(),
                        pageOne.path("content").get(0).path("code").asText()))
                .containsExactly(pagePrefix + "_A", pagePrefix + "_B", pagePrefix + "_C");
    }

    @Test
    void requestIdSecretsAreDroppedFromAuditDatabaseAndQueryResponse() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        String random = UUID.randomUUID().toString().replace("-", "");
        String rawPassword = "P" + random + "a9!";
        String csrfSentinel = "csrf-" + random;
        String sessionSentinel = "session-" + random;
        String cookieSentinel = "OBSSESSION=" + random;
        String ingestSentinel = "ingest-token-" + random;
        String unsafeRequestId = "Bearer " + rawPassword + "; " + csrfSentinel + "; "
                + cookieSentinel + "; " + sessionSentinel + "; " + ingestSentinel;
        String username = "request-id-secret." + SEQUENCE.incrementAndGet();

        mockMvc.perform(post("/api/v1/security/users").session(session).with(csrf())
                        .header("X-Request-Id", unsafeRequestId)
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username, "displayName", "request id test",
                                "password", rawPassword, "roles", Set.of("VIEWER")))))
                .andExpect(status().isOk());

        MvcResult audit = mockMvc.perform(get("/api/v1/security/audit-events")
                        .param("action", "USER_CREATED").param("page", "0").param("size", "50")
                        .session(session))
                .andExpect(status().isOk()).andReturn();
        String body = audit.getResponse().getContentAsString();
        assertThat(body).doesNotContain(rawPassword, csrfSentinel, sessionSentinel, cookieSentinel, ingestSentinel,
                unsafeRequestId);
        assertThat(auditRepository.findAll().stream()
                .map(com.observability.model.SecurityAuditEvent::getRequestId)
                .noneMatch(unsafeRequestId::equals)).isTrue();
    }

    @Test
    void weakPasswordAndUnknownRoleAreIndependentlyRejectedAtomically() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        long before = userRepository.count();
        String weakUsername = "weak-user-" + SEQUENCE.incrementAndGet();
        MvcResult weak = mockMvc.perform(post("/api/v1/security/users").session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", weakUsername, "displayName", "Weak", "password", "short",
                                "roles", List.of("VIEWER")))))
                .andExpect(status().isBadRequest()).andReturn();
        assertErrorContract(weak, 400101);
        assertThat(userRepository.findByUsername(weakUsername)).isEmpty();
        assertThat(userRepository.count()).isEqualTo(before);

        String unknownRoleUsername = "unknown-role-user-" + SEQUENCE.incrementAndGet();
        MvcResult unknown = mockMvc.perform(post("/api/v1/security/users").session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", unknownRoleUsername, "displayName", "Unknown role",
                                "password", randomPassword(), "roles", List.of("NO_SUCH_ROLE")))))
                .andExpect(status().isBadRequest()).andReturn();
        assertErrorContract(unknown, 400101);
        assertThat(userRepository.findByUsername(unknownRoleUsername)).isEmpty();
        assertThat(userRepository.count()).isEqualTo(before);
    }

    @Test
    void reenableAndRealUnlockUpdateAuthVersionAuditAndExpireSessionsAfterCommit() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        AuthUser target = createUser("VIEWER", false);
        MockHttpSession adminSession = login(admin, password());
        MockHttpSession targetSession = login(target, password());
        AuthUser beforeDisable = userRepository.findById(target.getId()).orElseThrow();
        mockMvc.perform(patch("/api/v1/security/users/{id}", target.getId()).session(adminSession).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "enabled", false, "version", beforeDisable.getVersion()))))
                .andExpect(status().isOk());
        AuthUser disabled = userRepository.findById(target.getId()).orElseThrow();
        assertThat(disabled.getAuthVersion()).isEqualTo(beforeDisable.getAuthVersion() + 1);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(targetSession)).andExpect(status().isUnauthorized());

        AuthUser beforeEnable = userRepository.findById(target.getId()).orElseThrow();
        mockMvc.perform(patch("/api/v1/security/users/{id}", target.getId()).session(adminSession).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "enabled", true, "version", beforeEnable.getVersion()))))
                .andExpect(status().isOk());
        AuthUser enabled = userRepository.findById(target.getId()).orElseThrow();
        assertThat(enabled.isEnabled()).isTrue();
        assertThat(enabled.getAuthVersion()).isEqualTo(beforeEnable.getAuthVersion() + 1);

        MockHttpSession unlockedSession = login(target, password());
        AuthUser locked = userRepository.findById(target.getId()).orElseThrow();
        locked.setFailedAttempts(5);
        locked.setLockedUntil(Instant.now().plusSeconds(600));
        userRepository.saveAndFlush(locked);
        long beforeUnlockAudit = auditRepository.count();
        long beforeUnlockAuthVersion = locked.getAuthVersion();
        AuthUser beforeUnlock = userRepository.findById(target.getId()).orElseThrow();
        mockMvc.perform(post("/api/v1/security/users/{id}/unlock", target.getId()).session(adminSession).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "version", beforeUnlock.getVersion()))))
                .andExpect(status().isOk());
        AuthUser afterUnlock = userRepository.findById(target.getId()).orElseThrow();
        assertThat(afterUnlock.getFailedAttempts()).isZero();
        assertThat(afterUnlock.getLockedUntil()).isNull();
        assertThat(afterUnlock.getAuthVersion()).isEqualTo(beforeUnlockAuthVersion + 1);
        assertThat(auditRepository.count()).isGreaterThan(beforeUnlockAudit);
        assertThat(auditRepository.findAll().stream().anyMatch(event -> "USER_UNLOCKED".equals(event.getAction())))
                .isTrue();
        mockMvc.perform(get("/api/v1/metrics/catalog").session(unlockedSession)).andExpect(status().isUnauthorized());
    }

    @Test
    void duplicateRoleAndPermissionCodesAndCustomRoleCodeMutationAreRejected() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        String code = "CUSTOM_DUPLICATE_ROLE_" + SEQUENCE.incrementAndGet();
        long roleId = createRoleViaApi(session, code, List.of("OBS_METRICS_READ"));
        MvcResult duplicateRole = mockMvc.perform(post("/api/v1/security/roles").session(session).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "code", code.toLowerCase(), "name", "Duplicate", "permissionCodes", List.of("OBS_METRICS_READ")))))
                .andExpect(status().isConflict()).andReturn();
        assertErrorContract(duplicateRole, 409101);

        AuthRole role = roleRepository.findById(roleId).orElseThrow();
        MvcResult duplicatePermissions = mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", roleId)
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of("OBS_METRICS_READ", "OBS_METRICS_READ"),
                                "version", role.getVersion()))))
                .andExpect(status().isBadRequest()).andReturn();
        assertErrorContract(duplicatePermissions, 400101);

        role = roleRepository.findById(roleId).orElseThrow();
        MvcResult immutableCode = mockMvc.perform(put("/api/v1/security/roles/{id}", roleId)
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", "CUSTOM_CHANGED", "name", "Changed", "version", role.getVersion()))))
                .andExpect(status().isConflict()).andReturn();
        assertErrorContract(immutableCode, 409101);
    }

    @Test
    void rolePermissionStaleVersionAndNoOpDoNotKickSessionsOrWriteAudit() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        AuthUser target = createUser("VIEWER", false);
        MockHttpSession adminSession = login(admin, password());
        MockHttpSession targetSession = login(target, password());
        String code = "CUSTOM_NOOP_ROLE_" + SEQUENCE.incrementAndGet();
        long roleId = createRoleViaApi(adminSession, code, List.of("OBS_METRICS_READ"));
        AuthRole current = roleRepository.findById(roleId).orElseThrow();
        AuthUser targetStored = userRepository.findById(target.getId()).orElseThrow();
        targetStored.setRoles(new LinkedHashSet<>(Set.of(current)));
        userRepository.saveAndFlush(targetStored);
        long beforeRoleVersion = current.getVersion();
        long beforeAuthVersion = userRepository.findById(target.getId()).orElseThrow().getAuthVersion();
        long beforeAudit = auditRepository.count();
        mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", roleId).session(adminSession).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of("OBS_METRICS_READ"), "version", beforeRoleVersion))))
                .andExpect(status().isOk());
        assertThat(roleRepository.findById(roleId).orElseThrow().getVersion()).isEqualTo(beforeRoleVersion);
        assertThat(userRepository.findById(target.getId()).orElseThrow().getAuthVersion()).isEqualTo(beforeAuthVersion);
        assertThat(auditRepository.count()).isEqualTo(beforeAudit);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(targetSession)).andExpect(status().isOk());

        AuthRole beforeUpdate = roleRepository.findById(roleId).orElseThrow();
        mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", roleId).session(adminSession).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of("OBS_METRICS_READ", "OBS_LOG_READ"),
                                "version", beforeUpdate.getVersion()))))
                .andExpect(status().isOk());
        AuthRole afterUpdate = roleRepository.findById(roleId).orElseThrow();
        MvcResult stale = mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", roleId)
                        .session(adminSession).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of("OBS_METRICS_READ"), "version", beforeUpdate.getVersion()))))
                .andExpect(status().isConflict()).andReturn();
        assertErrorContract(stale, 409101);
        assertThat(roleRepository.findById(roleId).orElseThrow().getVersion()).isEqualTo(afterUpdate.getVersion());
    }

    @Test
    void auditFiltersExposeActorActionTargetOutcomeAndTimeWindowAndAffectedUserCount() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        Instant from = Instant.now().minusSeconds(2);
        String code = "CUSTOM_AUDIT_ROLE_" + SEQUENCE.incrementAndGet();
        long roleId = createRoleViaApi(session, code, List.of("OBS_METRICS_READ"));
        AuthUser first = createUser(code, false);
        AuthUser second = createUser(code, false);
        AuthRole role = roleRepository.findById(roleId).orElseThrow();
        AuthUser storedFirst = userRepository.findById(first.getId()).orElseThrow();
        storedFirst.setRoles(new LinkedHashSet<>(Set.of(role)));
        userRepository.saveAndFlush(storedFirst);
        AuthUser storedSecond = userRepository.findById(second.getId()).orElseThrow();
        storedSecond.setRoles(new LinkedHashSet<>(Set.of(role)));
        userRepository.saveAndFlush(storedSecond);
        AuthRole before = roleRepository.findById(roleId).orElseThrow();
        mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", roleId).session(session).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of("OBS_METRICS_READ", "OBS_LOG_READ"),
                                "version", before.getVersion()))))
                .andExpect(status().isOk());
        Instant to = Instant.now().plusSeconds(2);

        MvcResult result = mockMvc.perform(get("/api/v1/security/audit-events").session(session)
                        .param("actorUsername", admin.getUsername()).param("action", "ROLE_PERMISSIONS_REPLACED")
                        .param("targetType", "AUTH_ROLE").param("outcome", "SUCCESS")
                        .param("from", from.toString()).param("to", to.toString()))
                .andExpect(status().isOk()).andReturn();
        JsonNode content = objectMapper.readTree(result.getResponse().getContentAsString()).path("data").path("content");
        assertThat(content).hasSize(1);
        JsonNode event = content.get(0);
        assertThat(event.path("actorUsername").asText()).isEqualTo(admin.getUsername());
        assertThat(event.path("action").asText()).isEqualTo("ROLE_PERMISSIONS_REPLACED");
        assertThat(event.path("targetType").asText()).isEqualTo("AUTH_ROLE");
        assertThat(event.path("outcome").asText()).isEqualTo("SUCCESS");
        assertThat(event.path("details").path("affectedUserCount").asInt()).isEqualTo(2);
        assertThat(event.path("details").has("authVersion")).isFalse();
    }

    @Test
    void taskFourWritesRequireCsrfAndViewerWithValidCsrfStillHasZeroWrites() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        AuthUser viewer = createUser("VIEWER", false);
        MockHttpSession adminSession = login(admin, password());
        MockHttpSession viewerSession = login(viewer, password());
        long before = userRepository.count();
        MvcResult csrfMissing = mockMvc.perform(post("/api/v1/security/users").session(adminSession)
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "username", "csrf-missing-" + SEQUENCE.incrementAndGet(),
                                "displayName", "CSRF", "password", randomPassword(), "roles", List.of("VIEWER")))))
                .andExpect(status().isForbidden()).andReturn();
        assertThat(csrfMissing.getResponse().getContentAsString()).doesNotContain("password");
        mockMvc.perform(post("/api/v1/security/users").session(viewerSession).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "username", "viewer-write-" + SEQUENCE.incrementAndGet(),
                                "displayName", "Viewer", "password", randomPassword(), "roles", List.of("VIEWER")))))
                .andExpect(status().isForbidden());
        assertThat(userRepository.count()).isEqualTo(before);
    }

    @Test
    void adminErrorsUseUniformCodeMessageAndDataShape() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        MvcResult notFound = mockMvc.perform(patch("/api/v1/security/users/999999999").session(session).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "displayName", "Missing", "version", 0))))
                .andExpect(status().isNotFound()).andReturn();
        assertErrorContract(notFound, 404101);
        MvcResult badRequest = mockMvc.perform(post("/api/v1/security/roles").session(session).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(Map.of(
                                "code", "bad code", "name", "Bad", "permissionCodes", List.of("OBS_METRICS_READ")))))
                .andExpect(status().isBadRequest()).andReturn();
        assertErrorContract(badRequest, 400101);
        AuthRole system = roleRepository.findByCode("SUPER_ADMIN").orElseThrow();
        MvcResult conflict = mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", system.getId())
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", PermissionCodes.ORDERED, "version", system.getVersion()))))
                .andExpect(status().isConflict()).andReturn();
        assertErrorContract(conflict, 409101);
    }

    @Test
    void customRolePermissionChangeUpdatesAllAssignedUsersAndExpiresTheirSessions() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession adminSession = login(admin, password());
        String code = "CUSTOM_SESSION_ROLE_" + SEQUENCE.incrementAndGet();
        long roleId = createRoleViaApi(adminSession, code, List.of("OBS_METRICS_READ"));
        AuthUser first = createUser(code, false);
        AuthUser second = createUser(code, false);
        MockHttpSession firstSession = login(first, password());
        MockHttpSession secondSession = login(second, password());
        AuthRole role = roleRepository.findById(roleId).orElseThrow();
        long firstAuthVersion = userRepository.findById(first.getId()).orElseThrow().getAuthVersion();
        long secondAuthVersion = userRepository.findById(second.getId()).orElseThrow().getAuthVersion();

        mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", roleId)
                        .session(adminSession).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of("OBS_METRICS_READ", "OBS_LOG_READ"),
                                "version", role.getVersion()))))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(first.getId()).orElseThrow().getAuthVersion())
                .isEqualTo(firstAuthVersion + 1);
        assertThat(userRepository.findById(second.getId()).orElseThrow().getAuthVersion())
                .isEqualTo(secondAuthVersion + 1);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(firstSession))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/metrics/catalog").session(secondSession))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rolePermissionRollbackKeepsPermissionsVersionsAndSessionsUnchanged() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        AuthUser target = createUser("VIEWER", false);
        MockHttpSession targetSession = login(target, password());
        String code = "CUSTOM_ROLLBACK_ROLE_" + SEQUENCE.incrementAndGet();
        AuthRole role = roleRepository.saveAndFlush(AuthRole.builder()
                .code(code).name("Rollback role").description("rollback")
                .systemRole(false).createdAt(Instant.now()).updatedAt(Instant.now())
                .permissions(new LinkedHashSet<>(Set.of(permissionRepository.findById("OBS_METRICS_READ").orElseThrow())))
                .build());
        AuthUser storedTarget = userRepository.findById(target.getId()).orElseThrow();
        storedTarget.setRoles(new LinkedHashSet<>(Set.of(role)));
        userRepository.saveAndFlush(storedTarget);
        AuthUser beforeTarget = userRepository.findById(target.getId()).orElseThrow();
        AuthRole beforeRole = roleRepository.findById(role.getId()).orElseThrow();
        CurrentUserPrincipal actor = CurrentUserPrincipal.from(userRepository.findById(admin.getId()).orElseThrow());
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.executeWithoutResult(status -> {
            roleAdminService.updatePermissions(actor, role.getId(),
                    new com.observability.security.dto.RolePermissionsRequest(
                            List.of("OBS_METRICS_READ", "OBS_LOG_READ"), beforeRole.getVersion()), null);
            status.setRollbackOnly();
        });

        assertThat(roleRepository.findById(role.getId()).orElseThrow().getPermissions())
                .extracting("code").containsExactly("OBS_METRICS_READ");
        assertThat(userRepository.findById(target.getId()).orElseThrow().getAuthVersion())
                .isEqualTo(beforeTarget.getAuthVersion());
        mockMvc.perform(get("/api/v1/metrics/catalog").session(targetSession))
                .andExpect(status().isOk());
    }

    @Test
    void staleRoleVersionReturnsConflictWithoutOverwritingRole() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        String code = "CUSTOM_STALE_ROLE_" + SEQUENCE.incrementAndGet();
        long roleId = createRoleViaApi(session, code, List.of("OBS_METRICS_READ"));
        AuthRole current = roleRepository.findById(roleId).orElseThrow();
        long staleVersion = current.getVersion();
        mockMvc.perform(put("/api/v1/security/roles/{id}", roleId)
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "First role update", "description", "changed", "version", staleVersion))))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/security/roles/{id}", roleId)
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Stale role update", "description", "stale", "version", staleVersion))))
                .andExpect(status().isConflict());
        assertThat(roleRepository.findById(roleId).orElseThrow().getName()).isEqualTo("First role update");
    }

    @Test
    void builtInRoleMetadataDeleteAndPermissionReductionAreRejected() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        AuthRole system = roleRepository.findByCode("SUPER_ADMIN").orElseThrow();

        mockMvc.perform(put("/api/v1/security/roles/{id}", system.getId())
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", "RENAMED_SUPER_ADMIN", "name", "Tampered", "description", "Tampered",
                                "version", system.getVersion()))))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/v1/security/roles/{id}", system.getId())
                        .param("version", Long.toString(system.getVersion()))
                        .session(session).with(csrf()))
                .andExpect(status().isConflict());
        mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", system.getId())
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", List.of("OBS_METRICS_READ"),
                                "version", system.getVersion()))))
                .andExpect(status().isConflict());
        assertThat(roleRepository.findByCode("SUPER_ADMIN")).isPresent();
    }

    @Test
    void roleReplacementAndPasswordResetUseVersionAndInvalidateSession() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        AuthUser target = createUser("VIEWER", false);
        MockHttpSession adminSession = login(admin, password());
        MockHttpSession targetSession = login(target, password());
        AuthUser stored = userRepository.findById(target.getId()).orElseThrow();
        String temporaryPassword = randomPassword();

        mockMvc.perform(put("/api/v1/security/users/{id}/roles", target.getId())
                        .session(adminSession).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "roleCodes", Set.of("OPERATOR"), "version", stored.getVersion()))))
                .andExpect(status().isOk());
        AuthUser roleChanged = userRepository.findById(target.getId()).orElseThrow();
        assertThat(roleChanged.getAuthVersion()).isEqualTo(stored.getAuthVersion() + 1);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(targetSession))
                .andExpect(status().isUnauthorized());

        MockHttpSession newTargetSession = login(target, password());
        AuthUser beforeReset = userRepository.findById(target.getId()).orElseThrow();
        mockMvc.perform(post("/api/v1/security/users/{id}/reset-password", target.getId())
                        .session(adminSession).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "temporaryPassword", temporaryPassword,
                                "version", beforeReset.getVersion()))))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(target.getId()).orElseThrow().isMustChangePassword()).isTrue();
        mockMvc.perform(get("/api/v1/metrics/catalog").session(newTargetSession))
                .andExpect(status().isUnauthorized());
        assertThat(userRepository.findById(target.getId()).orElseThrow().getAuthVersion())
                .isGreaterThan(beforeReset.getAuthVersion());
    }

    @Test
    void staleUserVersionReturnsConflictWithoutOverwritingNewState() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        AuthUser target = createUser("VIEWER", false);
        MockHttpSession session = login(admin, password());
        AuthUser first = userRepository.findById(target.getId()).orElseThrow();
        mockMvc.perform(patch("/api/v1/security/users/{id}", target.getId())
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "displayName", "First update", "version", first.getVersion()))))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/v1/security/users/{id}", target.getId())
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "displayName", "Stale update", "version", first.getVersion()))))
                .andExpect(status().isConflict());
        assertThat(userRepository.findById(target.getId()).orElseThrow().getDisplayName())
                .isEqualTo("First update");
    }

    @Test
    void customRoleCrudPermissionCatalogAndReferencedDeleteConflict() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        String code = "CUSTOM_TASK4_" + SEQUENCE.incrementAndGet();

        MvcResult create = mockMvc.perform(post("/api/v1/security/roles").session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code, "name", "Custom task4",
                                "description", "Custom role",
                                "permissionCodes", Set.of("OBS_METRICS_READ")))))
                .andExpect(status().isOk()).andReturn();
        long roleId = objectMapper.readTree(create.getResponse().getContentAsString()).path("data").path("id").asLong();
        AuthRole role = roleRepository.findById(roleId).orElseThrow();
        assertThat(role.isSystemRole()).isFalse();

        AuthUser target = createUser(code, false);
        AuthRole referenced = roleRepository.findById(roleId).orElseThrow();
        mockMvc.perform(delete("/api/v1/security/roles/{id}", roleId).param("version", Long.toString(referenced.getVersion()))
                        .session(session).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(result -> assertThat(objectMapper.readTree(result.getResponse().getContentAsString())
                        .path("data").path("referenceCount").asLong()).isEqualTo(1));
        assertThat(roleRepository.findById(roleId)).isPresent();
        assertThat(target.getRoles()).isNotEmpty();

        AuthRole current = roleRepository.findById(roleId).orElseThrow();
        mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", roleId)
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", Set.of("OBS_METRICS_READ", "UNKNOWN_PERMISSION"),
                                "version", current.getVersion()))))
                .andExpect(status().isBadRequest());
        assertThat(roleRepository.findById(roleId).orElseThrow().getPermissions())
                .extracting("code").containsExactly("OBS_METRICS_READ");

        AuthRole system = roleRepository.findByCode("SUPER_ADMIN").orElseThrow();
        mockMvc.perform(put("/api/v1/security/roles/{id}/permissions", system.getId())
                        .session(session).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "permissionCodes", Set.of("OBS_METRICS_READ"),
                                "version", system.getVersion()))))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/security/permissions").session(session))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("INGEST_TELEMETRY"));
    }

    @Test
    void auditIsReverseChronologicalAndDoesNotReturnCredentialMaterial() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        MockHttpSession session = login(admin, password());
        String rawPassword = randomPassword();
        String displaySentinel = "display-sentinel-" + UUID.randomUUID();
        String auditUsername = "audit.user." + SEQUENCE.incrementAndGet();
        mockMvc.perform(post("/api/v1/security/users").session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", auditUsername, "displayName", displaySentinel,
                                "password", rawPassword, "roles", Set.of("VIEWER")))))
                .andExpect(status().isOk());

        MvcResult result = mockMvc.perform(get("/api/v1/security/audit-events")
                        .param("page", "0").param("size", "20").session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode content = objectMapper.readTree(result.getResponse().getContentAsString()).path("data").path("content");
        assertThat(content.size()).isPositive();
        assertThat(content.get(0).has("detailsJson")).isFalse();
        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain("password", "passwordHash", "CSRF", "Cookie", "Authorization",
                rawPassword, displaySentinel);
        assertThat(auditRepository.findAll().stream().map(com.observability.model.SecurityAuditEvent::getDetailsJson)
                .noneMatch(details -> details != null && details.contains(displaySentinel))).isTrue();
        for (int i = 1; i < content.size(); i++) {
            assertThat(content.get(i).path("occurredAt").asText())
                    .isLessThanOrEqualTo(content.get(i - 1).path("occurredAt").asText());
        }
    }

    @Test
    void rollbackDoesNotInvalidateExistingTargetSession() throws Exception {
        AuthUser admin = createUser("SUPER_ADMIN", false);
        AuthUser target = createUser("VIEWER", false);
        MockHttpSession targetSession = login(target, password());
        AuthUser current = userRepository.findById(target.getId()).orElseThrow();
        CurrentUserPrincipal actor = CurrentUserPrincipal.from(userRepository.findById(admin.getId()).orElseThrow());

        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.executeWithoutResult(status -> {
            userAdminService.updateUser(actor, target.getId(), "Will rollback", false, current.getVersion(), null);
            status.setRollbackOnly();
        });

        assertThat(userRepository.findById(target.getId()).orElseThrow().isEnabled()).isTrue();
        mockMvc.perform(get("/api/v1/metrics/catalog").session(targetSession))
                .andExpect(status().isOk());
    }

    private void createUserViaApi(MockHttpSession session, String username, String rawPassword, String role)
            throws Exception {
        mockMvc.perform(post("/api/v1/security/users").session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username, "displayName", username,
                                "password", rawPassword, "roles", Set.of(role)))))
                .andExpect(status().isOk());
    }

    private AuthUser createUser(String roleCode, boolean mustChangePassword) {
        String username = "task4-user-" + SEQUENCE.incrementAndGet();
        AuthRole role = roleRepository.findByCode(roleCode).orElseThrow();
        Instant now = Instant.now();
        return userRepository.saveAndFlush(AuthUser.builder()
                .username(username).displayName(username)
                .passwordHash(passwordEncoder.encode(password()))
                .enabled(true).mustChangePassword(mustChangePassword)
                .failedAttempts(0).passwordChangedAt(now).authVersion(0)
                .createdAt(now).updatedAt(now)
                .roles(new LinkedHashSet<>(Set.of(role))).build());
    }

    private MockHttpSession login(AuthUser user, String rawPassword) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/api/v1/auth/login").session(session)
                        .with(csrf())
                        .contentType("application/x-www-form-urlencoded")
                        .param("username", user.getUsername()).param("password", rawPassword))
                .andExpect(status().isOk());
        return session;
    }

    private void disableOtherSuperAdmins(Long keepId) {
        disableOtherSuperAdmins(Set.of(keepId));
    }

    private void disableOtherSuperAdmins(Set<Long> keepIds) {
        userRepository.findAll().stream()
                .filter(user -> !keepIds.contains(user.getId()))
                .filter(user -> user.isEnabled() && user.getRoles().stream().anyMatch(role -> "SUPER_ADMIN".equals(role.getCode())))
                .forEach(user -> {
                    user.setEnabled(false);
                    userRepository.saveAndFlush(user);
                });
    }

    private ConcurrentOutcome concurrentUpdate(CountDownLatch ready, CountDownLatch start,
                                               CurrentUserPrincipal actor, Long targetId, long version)
            throws InterruptedException {
        try {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            userAdminService.updateUser(actor, targetId, null, false, version, null);
            return ConcurrentOutcome.okOutcome();
        } catch (SecurityAdminException exception) {
            return ConcurrentOutcome.conflict(exception.getHttpStatus(), exception.getMessage());
        }
    }

    private ConcurrentOutcome concurrentRoleReplace(CountDownLatch ready, CountDownLatch start,
                                                    CurrentUserPrincipal actor, Long targetId, long version)
            throws InterruptedException {
        try {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            userAdminService.replaceRoles(actor, targetId, List.of("VIEWER"), version, null);
            return ConcurrentOutcome.okOutcome();
        } catch (SecurityAdminException exception) {
            return ConcurrentOutcome.conflict(exception.getHttpStatus(), exception.getMessage());
        }
    }

    private ConcurrentOutcome awaitOutcome(Future<ConcurrentOutcome> future) throws Exception {
        try {
            return future.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof AssertionError assertionError) {
                throw assertionError;
            }
            throw new AssertionError("concurrent security operation failed outside the approved business conflict",
                    cause);
        }
    }

    private void assertErrorContract(MvcResult result, int expectedCode) throws Exception {
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.path("code").asInt()).isEqualTo(expectedCode);
        assertThat(body.has("message")).isTrue();
        assertThat(body.has("data")).isTrue();
    }

    private record ConcurrentOutcome(boolean success, int httpStatus, String message) {
        private static ConcurrentOutcome okOutcome() {
            return new ConcurrentOutcome(true, 200, "ok");
        }

        private static ConcurrentOutcome conflict(int httpStatus, String message) {
            return new ConcurrentOutcome(false, httpStatus, message);
        }
    }

    private long createRoleViaApi(MockHttpSession session, String code, List<String> permissionCodes)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/security/roles").session(session).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code, "name", code, "description", "Task4 role",
                                "permissionCodes", permissionCodes))))
                .andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private String password() {
        return TEST_PASSWORD;
    }

    private static String randomPassword() {
        return "P" + UUID.randomUUID().toString().replace("-", "") + "a9!";
    }

}
