package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.model.AlertEvent;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessHistoricalAdjudication;
import com.observability.model.ObsAccessMigration;
import com.observability.model.ObsUserScopePair;
import com.observability.model.ObsUserSystemScope;
import com.observability.model.SecurityAuditEvent;
import com.observability.repository.AccessHistoricalAdjudicationRepository;
import com.observability.repository.AccessMigrationRepository;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.SecurityAuditEventRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.security.dto.AccessSourceDto;
import com.observability.security.dto.HistoricalAdjudicationResolveRequest;
import com.observability.security.dto.RoleAccessCommitRequest;
import com.observability.security.dto.RoleAccessPreviewRequest;
import com.observability.security.dto.RoleCreateRequest;
import com.observability.security.dto.RoleResponse;
import com.observability.security.dto.UserEffectiveAccessResponse;
import com.observability.security.dto.UserLegacyMigrateToRoleRequest;
import com.observability.security.dto.UserScopePairRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topic 87 Round 7 unified lifecycle verification with an independent pure-Java authorization
 * reference model, covering Group N (all resurrection variants & historical coexistence),
 * Group O (ambiguous revoke 409 contract, sourceId disambiguation & audit sanitization),
 * historical Round 5 mixed USER_DIRECT audit & cutover gate, sibling controller operation-scope
 * guards, AccessSourceDto.revocable flags, superseded batch abandonment, and concurrent revision bumps.
 */
@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-systems=false",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.metrics.cache.enabled=false",
                "observability.metrics.query-source=sql",
                "spring.task.scheduling.enabled=false"
        })
@AutoConfigureMockMvc
class Topic87Round7UnifiedLifecycleAndReferenceModelTest {

    private static final String BOOTSTRAP_USER = "r7-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BOOTSTRAP_PASS = "R7Admin!" + UUID.randomUUID().toString().substring(0, 12);
    private static final String TEST_PASS = "R7User!" + UUID.randomUUID().toString().substring(0, 12);
    private static final AtomicInteger SEQ = new AtomicInteger();

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:r7-refmodel-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USER);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASS);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObsSystemRepository systemRepository;
    @Autowired private AuthUserRepository userRepository;
    @Autowired private AuthRoleRepository roleRepository;
    @Autowired private UserScopePairRepository userScopePairRepository;
    @Autowired private UserSystemScopeRepository userSystemScopeRepository;
    @Autowired private AccessMigrationRepository accessMigrationRepository;
    @Autowired private AccessHistoricalAdjudicationRepository adjudicationRepository;
    @Autowired private SecurityAuditEventRepository auditRepository;
    @Autowired private AlertEventRepository alertEventRepository;
    @Autowired private SystemScopeService systemScopeService;
    @Autowired private SystemScopeAdminService systemScopeAdminService;
    @Autowired private AccessRevisionService accessRevisionService;
    @Autowired private RoleAdminService roleAdminService;
    @Autowired private RoleAccessService roleAccessService;
    @Autowired private UserAdminService userAdminService;
    @Autowired private UserAccessService userAccessService;
    @Autowired private AccessMigrationService accessMigrationService;
    @Autowired private SecurityAuditService auditService;

    private AuthUser superAdmin;
    private CurrentUserPrincipal superPrincipal;

    @BeforeEach
    void setupFixtures() {
        accessRevisionService.setUnavailableForTest(false);
        ensureSystem("sys-a", "Mobile Bank A", "ACTIVE");
        ensureSystem("sys-b", "Credit Card B", "ACTIVE");
        ensureSystem("sys-c", "Sentinel C", "ACTIVE");
        ensureMigrationReady();
        superAdmin = userRepository.findByUsername(BOOTSTRAP_USER).orElseThrow();
        superAdmin.setMustChangePassword(false);
        superAdmin = userRepository.saveAndFlush(superAdmin);
        superPrincipal = CurrentUserPrincipal.from(superAdmin);
    }

    @AfterEach
    void cleanup() {
        accessRevisionService.setUnavailableForTest(false);
        jdbcTemplate.update("DELETE FROM obs_access_historical_adjudication");
        jdbcTemplate.update("DELETE FROM alert_events");
        jdbcTemplate.update("DELETE FROM security_audit_event");
        jdbcTemplate.update("DELETE FROM obs_user_scope_pair");
        jdbcTemplate.update("DELETE FROM obs_user_system_scope");
        jdbcTemplate.update("DELETE FROM obs_access_migration");
        jdbcTemplate.update("DELETE FROM obs_role_system_scope");
        jdbcTemplate.update("DELETE FROM obs_access_preview");
        jdbcTemplate.update("DELETE FROM obs_access_idempotency");
        jdbcTemplate.update("DELETE FROM auth_user_role WHERE user_id IN (SELECT id FROM auth_user WHERE username <> ?)", BOOTSTRAP_USER);
        jdbcTemplate.update("DELETE FROM auth_user WHERE username <> ?", BOOTSTRAP_USER);
        jdbcTemplate.update("DELETE FROM auth_role_permission WHERE role_id IN (SELECT id FROM auth_role WHERE system_role = FALSE)");
        jdbcTemplate.update("DELETE FROM auth_role WHERE system_role = FALSE");
    }

    // -------------------------------------------------------------------------
    // Test 1: Independent Reference Model Continuous 14-Step Lifecycle Sequence
    // -------------------------------------------------------------------------
    @Test
    void r7_independentReferenceModelContinuousLifecycleSequence() throws Exception {
        IndependentAuthReferenceModel model = new IndependentAuthReferenceModel(Set.of("sys-a", "sys-b", "sys-c"));
        Set<String> logAndMetric = Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ);

        AuthRole roleB = createCustomRole("R7_M1_B_" + SEQ.incrementAndGet(), logAndMetric, Set.of("sys-b"));
        AuthRole roleUnscoped1 = createCustomRole("R7_M1_U1_" + SEQ.incrementAndGet(), logAndMetric, Set.of());
        AuthRole roleUnscoped2 = createCustomRole("R7_M1_U2_" + SEQ.incrementAndGet(), logAndMetric, Set.of());
        AuthRole roleC = createCustomRole("R7_M1_C_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-c"));

        model.registerRole(roleB.getId(), roleB.getCode(), logAndMetric, Set.of("sys-b"));
        model.registerRole(roleUnscoped1.getId(), roleUnscoped1.getCode(), logAndMetric, Set.of());
        model.registerRole(roleUnscoped2.getId(), roleUnscoped2.getCode(), logAndMetric, Set.of());
        model.registerRole(roleC.getId(), roleC.getCode(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-c"));

        // Step 1: Role grant B to u1; also create u2 (pre-87 historical legacy scope) and u3 (pure role-scoped C).
        AuthUser u1 = createUser("r7-m1-u1-" + SEQ.incrementAndGet(), Set.of(roleB));
        AuthUser u2 = createUser("r7-m1-u2-" + SEQ.incrementAndGet(), Set.of(roleUnscoped1));
        AuthUser u3 = createUser("r7-m1-u3-" + SEQ.incrementAndGet(), Set.of(roleC));
        ObsUserSystemScope u2Pre87 = legacyGrantRow(u2.getId(), "sys-c");

        model.registerUser(u1.getId(), u1.getUsername(), true, Set.of(roleB.getId()));
        model.registerUser(u2.getId(), u2.getUsername(), true, Set.of(roleUnscoped1.getId()));
        model.registerUser(u3.getId(), u3.getUsername(), true, Set.of(roleC.getId()));
        model.addPre87LegacyScope(u2.getId(), "sys-c", u2Pre87.getId());

        List<AuthUser> allUsers = List.of(u1, u2, u3);
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);
        assertAllUsersMatchModel(model, allUsers, "step-01-role-grant-B");

        // Step 2: Legacy API grant A to u1
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("userId", u1.getId(), "systemKey", "sys-a"))))
                .andExpect(status().isOk());
        model.grantLegacyApi(u1.getId(), "sys-a", captureActiveSourceIds(u1.getId(), "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT));
        assertAllUsersMatchModel(model, allUsers, "step-02-legacy-api-grant-A");

        // Step 3: Paired direct grant (OBS_LOG_READ, sys-a) with null approvalRef
        userAccessService.grantUserScopePair(superPrincipal, u1.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", null), null);
        String step3DirectId = captureActiveSourceId(u1.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_USER_DIRECT);
        model.grantUserDirect(u1.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", step3DirectId, null);
        assertAllUsersMatchModel(model, allUsers, "step-03-paired-direct-grant-A");

        // Step 4: Partial revoke (OBS_LOG_READ, sys-a, LEGACY_API_DIRECT)
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", u1.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT))
                .andExpect(status().isOk());
        model.revokePair(u1.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        assertAllUsersMatchModel(model, allUsers, "step-04-partial-revoke-legacy-api-log-A");

        // Step 5: Replace role B with unscoped role (USER_DIRECT keeps LOG on A; LEGACY_API_DIRECT keeps METRICS on A)
        AuthUser u1Fresh = userRepository.findById(u1.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal, u1.getId(), List.of(roleUnscoped1.getCode()), u1Fresh.getVersion(), null);
        model.replaceUserRoles(u1.getId(), Set.of(roleUnscoped1.getId()));
        assertAllUsersMatchModel(model, allUsers, "step-05-replace-role-B-with-unscoped");

        // Step 6: Revoke (OBS_LOG_READ, sys-a, USER_DIRECT) -> last LOG source gone -> LOG=[], METRICS=[sys-a]
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", u1.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_USER_DIRECT))
                .andExpect(status().isOk());
        model.revokePair(u1.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_USER_DIRECT, null);
        assertThat(model.systemsFor(u1.getId(), PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(model.systemsFor(u1.getId(), PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertAllUsersMatchModel(model, allUsers, "step-06-revoke-last-log-source");

        // Step 7: Change roles again (unscoped1 -> unscoped2) -> LOG MUST STAY [] (zero resurrection!)
        u1Fresh = userRepository.findById(u1.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal, u1.getId(), List.of(roleUnscoped2.getCode()), u1Fresh.getVersion(), null);
        model.replaceUserRoles(u1.getId(), Set.of(roleUnscoped2.getId()));
        assertThat(model.systemsFor(u1.getId(), PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(model.systemsFor(u1.getId(), PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertAllUsersMatchModel(model, allUsers, "step-07-change-role-again-zero-resurrection");

        // Step 8: Explicit re-grant (OBS_LOG_READ, sys-a) via paired USER_DIRECT
        userAccessService.grantUserScopePair(superPrincipal, u1.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-REGRANT"), null);
        String step8DirectId = captureActiveSourceId(u1.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_USER_DIRECT);
        assertThat(step8DirectId).isNotEqualTo(step3DirectId).matches(".*:i[0-9a-f]{8}$");
        model.grantUserDirect(u1.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", step8DirectId, "CHG-REGRANT");
        assertAllUsersMatchModel(model, allUsers, "step-08-explicit-regrant-user-direct");

        // Step 9: Migration baseline -> expand -> shadowDiff -> abandonBatch (live unchanged)
        var abandonedBaseline = accessMigrationService.captureBaseline(superPrincipal);
        var abandonedExpand = accessMigrationService.expandLegacyPairs(superPrincipal, abandonedBaseline.batchId());
        assertThat(abandonedExpand.insertedCount()).isGreaterThan(0);
        var abandonedDiff = accessMigrationService.runShadowDiff(superPrincipal, abandonedBaseline.batchId(), null, null);
        assertThat(abandonedDiff.passed()).isTrue();
        assertThat(abandonedDiff.addedCount()).isZero();
        assertThat(abandonedDiff.lostCount()).isZero();
        var abandonReport = accessMigrationService.abandonBatch(superPrincipal, abandonedBaseline.batchId());
        assertThat(abandonReport.status()).isEqualTo(ObsAccessMigration.STATUS_ABANDONED);
        assertAllUsersMatchModel(model, allUsers, "step-09-migration-abandon-unchanged");

        // Step 10: Migration baseline -> expand -> shadowDiff -> cutover (added=0, lost=0)
        var cutoverBaseline = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, cutoverBaseline.batchId());
        var cutoverDiff = accessMigrationService.runShadowDiff(superPrincipal, cutoverBaseline.batchId(), null, null);
        assertThat(cutoverDiff.passed()).isTrue();
        assertThat(cutoverDiff.addedCount()).isZero();
        assertThat(cutoverDiff.lostCount()).isZero();
        var cutoverReport = accessMigrationService.cutover(superPrincipal, cutoverBaseline.batchId());
        assertThat(cutoverReport.status()).isEqualTo(ObsAccessMigration.STATUS_COMPLETED);
        model.completeMigration(cutoverBaseline.batchId());
        assertAllUsersMatchModel(model, allUsers, "step-10-migration-cutover-completed");

        // Step 11: Post-cutover legacy API grant B -> immediately effective
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("userId", u1.getId(), "systemKey", "sys-b"))))
                .andExpect(status().isOk());
        model.grantLegacyApi(u1.getId(), "sys-b", captureActiveSourceIds(u1.getId(), "sys-b", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT));
        assertAllUsersMatchModel(model, allUsers, "step-11-post-cutover-legacy-api-grant-B");

        // Step 12: Post-cutover revoke (OBS_METRICS_READ, sys-b, LEGACY_API_DIRECT) -> LOG keeps B, METRICS loses B
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", u1.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_METRICS_READ)
                        .param("systemKey", "sys-b")
                        .param("sourceKind", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT))
                .andExpect(status().isOk());
        model.revokePair(u1.getId(), PermissionCodes.OBS_METRICS_READ, "sys-b", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        assertThat(model.systemsFor(u1.getId(), PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a", "sys-b");
        assertThat(model.systemsFor(u1.getId(), PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertAllUsersMatchModel(model, allUsers, "step-12-post-cutover-revoke-metrics-B");

        // Step 13: Revoke remaining legacy source on A -> obs_user_system_scope(u1, sys-a) cleaned!
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", u1.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_METRICS_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT))
                .andExpect(status().isOk());
        model.revokePair(u1.getId(), PermissionCodes.OBS_METRICS_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        assertThat(systemScopeAdminService.grantedSystemKeys(u1.getId())).containsExactly("sys-b");
        assertAllUsersMatchModel(model, allUsers, "step-13-revoke-remaining-legacy-A-cleaned");

        // Step 14: Final full verification across all users (pairs, sources, revocable, legacy table, HTTP logs)
        assertAllUsersMatchModel(model, allUsers, "step-14-final-recheck");
    }

    // -------------------------------------------------------------------------
    // Test 2: Group N — All Resurrection Variants & Historical Coexistence
    // -------------------------------------------------------------------------
    @Test
    void r7_groupN_allResurrectionVariantsAndHistoricalCoexistence() throws Exception {
        Set<String> perms = Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ);
        AuthRole roleB = createCustomRole("R7_N_B_" + SEQ.incrementAndGet(), perms, Set.of("sys-b"));
        AuthRole roleUnscoped = createCustomRole("R7_N_U_" + SEQ.incrementAndGet(), perms, Set.of());
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);

        // (a) Forward (revoke LOG, keep METRICS) + replace role with unscoped -> LOG=[], METRICS=[sys-a], HTTP /logs 403
        AuthUser uA = createUser("r7-na-" + SEQ.incrementAndGet(), Set.of(roleB));
        grantLegacyApiHttp(sup, uA.getId(), "sys-a");
        userAccessService.revokeUserScopePair(superPrincipal, uA.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        userAdminService.replaceRoles(superPrincipal, uA.getId(), List.of(roleUnscoped.getCode()),
                userRepository.findById(uA.getId()).orElseThrow().getVersion(), null);
        CurrentUserPrincipal pA = CurrentUserPrincipal.from(userRepository.findById(uA.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pA, PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(pA, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        mockMvc.perform(get("/api/v1/logs").param("systemKey", "sys-a").session(login(uA.getUsername(), TEST_PASS)))
                .andExpect(status().isForbidden());

        // (b) Reverse (revoke METRICS, keep LOG) + replace role with unscoped -> LOG=[sys-a], METRICS=[]
        AuthUser uB = createUser("r7-nb-" + SEQ.incrementAndGet(), Set.of(roleB));
        grantLegacyApiHttp(sup, uB.getId(), "sys-a");
        userAccessService.revokeUserScopePair(superPrincipal, uB.getId(),
                PermissionCodes.OBS_METRICS_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        userAdminService.replaceRoles(superPrincipal, uB.getId(), List.of(roleUnscoped.getCode()),
                userRepository.findById(uB.getId()).orElseThrow().getVersion(), null);
        CurrentUserPrincipal pB = CurrentUserPrincipal.from(userRepository.findById(uB.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pB, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(pB, PermissionCodes.OBS_METRICS_READ)).isEmpty();
        mockMvc.perform(get("/api/v1/logs").param("systemKey", "sys-a").session(login(uB.getUsername(), TEST_PASS)))
                .andExpect(status().isOk());

        // (c) Clear role scope (sys-b -> []) via RoleAccessService.previewAccess + commitAccess -> revoked LOG stays []
        AuthRole roleClearable = createCustomRole("R7_N_CLR_" + SEQ.incrementAndGet(), perms, Set.of("sys-b"));
        AuthUser uC = createUser("r7-nc-" + SEQ.incrementAndGet(), Set.of(roleClearable));
        grantLegacyApiHttp(sup, uC.getId(), "sys-a");
        userAccessService.revokeUserScopePair(superPrincipal, uC.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        var preview = roleAccessService.previewAccess(superPrincipal, roleClearable.getId(),
                new RoleAccessPreviewRequest(List.copyOf(perms), List.of(), null, null, roleClearable.getVersion()), null);
        roleAccessService.commitAccess(superPrincipal, roleClearable.getId(),
                new RoleAccessCommitRequest(List.copyOf(perms), List.of(), null, null,
                        preview.previewId(), roleClearable.getVersion(), "r7-nc-commit-" + UUID.randomUUID()), null);
        CurrentUserPrincipal pC = CurrentUserPrincipal.from(userRepository.findById(uC.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pC, PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(pC, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // (d) Remove last scoped role (user has scoped B + unscoped role, remove B) -> revoked LOG stays []
        AuthUser uD = createUser("r7-nd-" + SEQ.incrementAndGet(), Set.of(roleB, roleUnscoped));
        grantLegacyApiHttp(sup, uD.getId(), "sys-a");
        userAccessService.revokeUserScopePair(superPrincipal, uD.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        userAdminService.replaceRoles(superPrincipal, uD.getId(), List.of(roleUnscoped.getCode()),
                userRepository.findById(uD.getId()).orElseThrow().getVersion(), null);
        CurrentUserPrincipal pD = CurrentUserPrincipal.from(userRepository.findById(uD.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pD, PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(pD, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // (e) Coexistence of genuine pre-87 obs_user_system_scope(u, sys-a) + POST /api/v1/admin/system-scope(u, sys-a)
        AuthUser uE = createUser("r7-ne-" + SEQ.incrementAndGet(), Set.of(roleUnscoped));
        ObsUserSystemScope pre87 = legacyGrantRow(uE.getId(), "sys-a");
        grantLegacyApiHttp(sup, uE.getId(), "sys-a");
        List<AccessSourceDto> logSourcesE = sourcesForPair(uE.getId(), PermissionCodes.OBS_LOG_READ, "sys-a");
        assertThat(logSourcesE).extracting(AccessSourceDto::sourceKind)
                .containsExactlyInAnyOrder(ObsUserScopePair.SOURCE_LEGACY_COMPAT, ObsUserScopePair.SOURCE_LEGACY_API_DIRECT);
        assertThat(logSourcesE).filteredOn(s -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(s.sourceKind()))
                .extracting(AccessSourceDto::sourceId)
                .containsExactly("hist-legacy:" + pre87.getId() + ":r" + roleUnscoped.getId() + ":" + PermissionCodes.OBS_LOG_READ);

        // Revoking LEGACY_API_DIRECT keeps LEGACY_COMPAT alive
        userAccessService.revokeUserScopePair(superPrincipal, uE.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        assertThat(sourcesForPair(uE.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceKind)
                .containsExactly(ObsUserScopePair.SOURCE_LEGACY_COMPAT);

        // Revoking LEGACY_COMPAT drops LOG with ZERO resurrection on subsequent role change; METRICS stays [sys-a]
        userAccessService.revokeUserScopePair(superPrincipal, uE.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_COMPAT, null);
        AuthRole roleUnscopedAlt = createCustomRole("R7_N_UA_" + SEQ.incrementAndGet(), perms, Set.of());
        userAdminService.replaceRoles(superPrincipal, uE.getId(), List.of(roleUnscopedAlt.getCode()),
                userRepository.findById(uE.getId()).orElseThrow().getVersion(), null);
        CurrentUserPrincipal pE = CurrentUserPrincipal.from(userRepository.findById(uE.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pE, PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(pE, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // (f) Revoke last remaining source on uF -> both LOG & METRICS []; explicit re-grant restores cleanly
        AuthUser uF = createUser("r7-nf-" + SEQ.incrementAndGet(), Set.of(roleUnscoped));
        grantLegacyApiHttp(sup, uF.getId(), "sys-a");
        userAccessService.revokeUserScopePair(superPrincipal, uF.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        userAccessService.revokeUserScopePair(superPrincipal, uF.getId(),
                PermissionCodes.OBS_METRICS_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null);
        CurrentUserPrincipal pF = CurrentUserPrincipal.from(userRepository.findById(uF.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pF, PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(pF, PermissionCodes.OBS_METRICS_READ)).isEmpty();
        assertThat(legacySystemsOf(uF.getId())).isEmpty();
        userAccessService.grantUserScopePair(superPrincipal, uF.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-RESTORE"), null);
        assertThat(systemScopeService.visibleSystemKeys(pF, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(pF, PermissionCodes.OBS_METRICS_READ)).isEmpty();

        // (g) Migration (baseline -> expand -> shadowDiff -> cutover) after partial revoke + role change
        //     passes with added=0, lost=0 and ZERO resurrection!
        var base = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, base.batchId());
        var diff = accessMigrationService.runShadowDiff(superPrincipal, base.batchId(), null, null);
        assertThat(diff.passed()).isTrue();
        assertThat(diff.addedCount()).isZero();
        assertThat(diff.lostCount()).isZero();
        accessMigrationService.cutover(superPrincipal, base.batchId());
        for (AuthUser revokedLogUser : List.of(uA, uC, uD, uE)) {
            CurrentUserPrincipal p = CurrentUserPrincipal.from(userRepository.findById(revokedLogUser.getId()).orElseThrow());
            assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ))
                    .as("No resurrection after cutover for " + revokedLogUser.getUsername())
                    .isEmpty();
            assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ))
                    .containsExactly("sys-a");
        }
        assertThat(systemScopeService.visibleSystemKeys(pB, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(pB, PermissionCodes.OBS_METRICS_READ)).isEmpty();
    }

    // -------------------------------------------------------------------------
    // Test 3: Group O — Ambiguous Revoke 409 Contract, sourceId Disambiguation & Audit
    // -------------------------------------------------------------------------
    @Test
    void r7_groupO_ambiguousRevoke409ContractSourceIdDisambiguationAndAudit() throws Exception {
        AuthRole logRole = createCustomRole("R7_O_LOG_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser u = createUser("r7-o-u-" + SEQ.incrementAndGet(), Set.of(logRole));
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);

        // Create ambiguous multi-source: USER_DIRECT + LEGACY_API_DIRECT on (OBS_LOG_READ, sys-a)
        userAccessService.grantUserScopePair(superPrincipal, u.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-O"), null);
        grantLegacyApiHttp(sup, u.getId(), "sys-a");

        // Also create ambiguous multi-source on sys-b for auth-check-order test
        userAccessService.grantUserScopePair(superPrincipal, u.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-b", "CHG-OB"), null);
        grantLegacyApiHttp(sup, u.getId(), "sys-b");

        long revBefore = accessRevisionService.currentAccessRevision();
        long authVerBefore = userRepository.findById(u.getId()).orElseThrow().getAuthVersion();
        long revokedAuditBefore = countAuditActions("USER_SCOPE_PAIR_REVOKED");
        long deniedAuditBefore = countAuditActions("USER_SCOPE_PAIR_REVOKE_DENIED");

        // Omit sourceKind, empty "", whitespace "   " -> ALL return 409 SCOPE_SOURCE_AMBIGUOUS
        for (String kindParam : new String[]{null, "", "   "}) {
            var req = delete("/api/v1/security/users/{id}/scope-pairs", u.getId()).session(sup).with(csrf())
                    .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                    .param("systemKey", "sys-a");
            if (kindParam != null) {
                req.param("sourceKind", kindParam);
            }
            String body = mockMvc.perform(req)
                    .andExpect(status().isConflict())
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).contains("SCOPE_SOURCE_AMBIGUOUS");
        }
        assertThat(sourcesForPair(u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceKind)
                .containsExactlyInAnyOrder(ObsUserScopePair.SOURCE_USER_DIRECT, ObsUserScopePair.SOURCE_LEGACY_API_DIRECT);
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revBefore);
        assertThat(userRepository.findById(u.getId()).orElseThrow().getAuthVersion()).isEqualTo(authVerBefore);
        assertThat(countAuditActions("USER_SCOPE_PAIR_REVOKED")).isEqualTo(revokedAuditBefore);
        assertThat(countAuditActions("USER_SCOPE_PAIR_REVOKE_DENIED")).isEqualTo(deniedAuditBefore + 3);

        // Auth-check order: A-only operator lacking sys-b gets HTTP 403 BEFORE 409 (zero ambiguity leak!)
        AuthRole opRoleA = createCustomRole("R7_O_OPA_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser opA = createUser("r7-o-opa-" + SEQ.incrementAndGet(), Set.of(opRoleA));
        String deniedBody = mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", u.getId())
                        .session(login(opA.getUsername(), TEST_PASS)).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-b"))
                .andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();
        assertThat(deniedBody).doesNotContain("SCOPE_SOURCE_AMBIGUOUS").doesNotContain("candidateCount");

        // Invalid sourceKind=BOGUS -> 400
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", u.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", "BOGUS"))
                .andExpect(status().isBadRequest());

        // Absent pair -> 404
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", u.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-c"))
                .andExpect(status().isNotFound());

        // ROLE source only -> 404 (role source untouched!)
        AuthRole roleOnlyC = createCustomRole("R7_O_RC_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-c"));
        AuthUser uRoleOnly = createUser("r7-o-ro-" + SEQ.incrementAndGet(), Set.of(roleOnlyC));
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uRoleOnly.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-c"))
                .andExpect(status().isNotFound());
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(uRoleOnly), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-c");

        // Single revocable source with omitted sourceKind -> 200 (backward compatible!)
        AuthUser uSingle = createUser("r7-o-sng-" + SEQ.incrementAndGet(), Set.of(logRole));
        userAccessService.grantUserScopePair(superPrincipal, uSingle.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-SNG"), null);
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uSingle.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a"))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(uSingle), PermissionCodes.OBS_LOG_READ))
                .isEmpty();

        // Two distinct ACTIVE LEGACY_COMPAT rows (from 2 different roles) on same (OBS_LOG_READ, sys-a)
        AuthRole compatRole1 = createCustomRole("R7_O_C1_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole compatRole2 = createCustomRole("R7_O_C2_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser uCompat = createUser("r7-o-cmp-" + SEQ.incrementAndGet(), Set.of(compatRole1, compatRole2));
        ObsUserSystemScope histRow = legacyGrantRow(uCompat.getId(), "sys-a");
        String srcId1 = "hist-legacy:" + histRow.getId() + ":r1";
        String srcId2 = "hist-legacy:" + histRow.getId() + ":r2";
        userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uCompat.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT).sourceId(srcId1)
                .sourceRoleId(compatRole1.getId()).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("legacy-test").createdAt(Instant.now()).build());
        userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uCompat.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT).sourceId(srcId2)
                .sourceRoleId(compatRole2.getId()).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("legacy-test").createdAt(Instant.now()).build());

        // sourceKind=LEGACY_COMPAT without sourceId -> 409 SCOPE_SOURCE_AMBIGUOUS
        String compatAmbig = mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uCompat.getId())
                        .session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_LEGACY_COMPAT))
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();
        assertThat(compatAmbig).contains("SCOPE_SOURCE_AMBIGUOUS");

        // sourceKind=LEGACY_COMPAT WITH exact sourceId -> 200, revokes ONLY that instance
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uCompat.getId())
                        .session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_LEGACY_COMPAT)
                        .param("sourceId", srcId1))
                .andExpect(status().isOk());
        assertThat(sourcesForPair(uCompat.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceId)
                .containsExactly(srcId2);

        // Revoking LEGACY_API_DIRECT writes USER_SCOPE_PAIR_REVOKED audit with sourceKind + sourceId preserved!
        String expectedLegacySourceId = captureActiveSourceId(
                u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT);
        assertThat(expectedLegacySourceId).matches("legacy-api:" + u.getId() + ":" + PermissionCodes.OBS_LOG_READ + ":sys-a:i[0-9a-f]{8}");
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", u.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT))
                .andExpect(status().isOk());
        SecurityAuditEvent revokedEv = auditRepository.findAll().stream()
                .filter(e -> "USER_SCOPE_PAIR_REVOKED".equals(e.getAction())
                        && String.valueOf(u.getId()).equals(e.getTargetId()))
                .findFirst()
                .orElseThrow();
        assertThat(revokedEv.getDetailsJson())
                .contains("\"sourceKind\":\"LEGACY_API_DIRECT\"")
                .contains("\"sourceId\":\"" + expectedLegacySourceId + "\"");
    }

    // -------------------------------------------------------------------------
    // Test 4: Historical Round 5 Mixed USER_DIRECT Audit & Cutover Gate
    // -------------------------------------------------------------------------
    @Test
    void r7_historicalRound5MixedUserDirectAuditAndCutoverGate() throws Exception {
        AuthRole logRole = createCustomRole("R7_H_LOG_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole readerRole = createCustomRole("R7_H_RDR_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));

        AuthUser uNative = createUser("r7-h-nat-" + SEQ.incrementAndGet(), Set.of(logRole));
        AuthUser uLegacyOrigin = createUser("r7-h-leg-" + SEQ.incrementAndGet(), Set.of(logRole));
        AuthUser uAmbig = createUser("r7-h-amb-" + SEQ.incrementAndGet(), Set.of(logRole));
        AuthUser nonSuper = createUser("r7-h-ns-" + SEQ.incrementAndGet(), Set.of(readerRole));

        Instant now = Instant.now();
        // User 1: provably native USER_DIRECT (USER_SCOPE_PAIR_GRANTED audit, custom approval "CHG-NATIVE")
        ObsUserScopePair pNative = userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uNative.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_USER_DIRECT)
                .sourceId("direct:" + uNative.getId() + ":OBS_LOG_READ:sys-a")
                .sourceRoleId(0L).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("admin").approvalRef("CHG-NATIVE").createdAt(now).build());
        auditService.record(superPrincipal, "USER_SCOPE_PAIR_GRANTED", "AUTH_USER",
                String.valueOf(uNative.getId()), "SUCCESS",
                Map.of("targetUserId", uNative.getId(), "permissionCode", PermissionCodes.OBS_LOG_READ,
                        "systemKey", "sys-a", "approvalRef", "CHG-NATIVE"), null);

        // User 2: provably legacy-API-origin (approvalRef="legacy-compat-api" + obs_user_system_scope + SYSTEM_SCOPE_GRANT, 0 USER_SCOPE_PAIR_GRANTED)
        ObsUserScopePair pLegacyOrigin = userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uLegacyOrigin.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_USER_DIRECT)
                .sourceId("direct:" + uLegacyOrigin.getId() + ":OBS_LOG_READ:sys-a")
                .sourceRoleId(0L).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("admin").approvalRef("legacy-compat-api").createdAt(now).build());
        legacyGrantRow(uLegacyOrigin.getId(), "sys-a");
        auditService.record(superPrincipal, "SYSTEM_SCOPE_GRANT", "USER_SYSTEM_SCOPE",
                String.valueOf(uLegacyOrigin.getId()), "SUCCESS",
                Map.of("systemKey", "sys-a"), null);

        // User 3: ambiguous conflict (approvalRef="legacy-compat-api" AND BOTH audits)
        ObsUserScopePair pAmbig = userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uAmbig.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_USER_DIRECT)
                .sourceId("direct:" + uAmbig.getId() + ":OBS_LOG_READ:sys-a")
                .sourceRoleId(0L).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("admin").approvalRef("legacy-compat-api").createdAt(now).build());
        legacyGrantRow(uAmbig.getId(), "sys-a");
        auditService.record(superPrincipal, "SYSTEM_SCOPE_GRANT", "USER_SYSTEM_SCOPE",
                String.valueOf(uAmbig.getId()), "SUCCESS",
                Map.of("systemKey", "sys-a"), null);
        auditService.record(superPrincipal, "USER_SCOPE_PAIR_GRANTED", "AUTH_USER",
                String.valueOf(uAmbig.getId()), "SUCCESS",
                Map.of("targetUserId", uAmbig.getId(), "permissionCode", PermissionCodes.OBS_LOG_READ,
                        "systemKey", "sys-a"), null);

        long pairCountBefore = userScopePairRepository.count();

        // Non-SUPER_ADMIN -> HTTP 403
        mockMvc.perform(get("/api/v1/security/access-migration/historical-direct-audit")
                        .session(login(nonSuper.getUsername(), TEST_PASS)))
                .andExpect(status().isForbidden());

        // SUPER_ADMIN -> HTTP 200 with exact classifications, cutoverBlocked=true, ZERO mutation
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);
        String auditJson = mockMvc.perform(get("/api/v1/security/access-migration/historical-direct-audit").session(sup))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(auditJson).path("data");
        assertThat(data.path("cutoverBlocked").asBoolean()).isTrue();
        assertThat(data.path("totalActiveUserDirectCount").asInt()).isEqualTo(3);
        assertThat(data.path("nativeCount").asInt()).isEqualTo(1);
        assertThat(data.path("legacyApiOriginCount").asInt()).isEqualTo(1);
        assertThat(data.path("ambiguousCount").asInt()).isEqualTo(1);
        Map<Long, String> classByPairId = new LinkedHashMap<>();
        for (JsonNode entry : data.path("entries")) {
            classByPairId.put(entry.path("pairId").asLong(), entry.path("classification").asText());
        }
        assertThat(classByPairId.get(pNative.getId())).isEqualTo(AccessMigrationService.CLASS_PROVABLY_NATIVE_USER_DIRECT);
        assertThat(classByPairId.get(pLegacyOrigin.getId())).isEqualTo(AccessMigrationService.CLASS_PROVABLY_LEGACY_API_ORIGIN);
        assertThat(classByPairId.get(pAmbig.getId())).isEqualTo(AccessMigrationService.CLASS_AMBIGUOUS_MANUAL_REVIEW_REQUIRED);
        assertThat(userScopePairRepository.count()).isEqualTo(pairCountBefore);

        // Shadow diff & cutover blocked with HTTP 409 HISTORICAL_MIXED_DIRECT_REVIEW_REQUIRED
        var baseline = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId());
        String blockedBody = mockMvc.perform(post("/api/v1/security/access-migration/{batchId}/shadow-diff", baseline.batchId())
                        .session(sup).with(csrf()))
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();
        assertThat(blockedBody).contains("HISTORICAL_MIXED_DIRECT_REVIEW_REQUIRED")
                .contains(AccessMigrationService.CLASS_PROVABLY_LEGACY_API_ORIGIN)
                .contains(AccessMigrationService.CLASS_AMBIGUOUS_MANUAL_REVIEW_REQUIRED);
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, baseline.batchId()))
                .isInstanceOf(SecurityAdminException.class);
        assertThat(userScopePairRepository.findById(pLegacyOrigin.getId())).isPresent();
        assertThat(userScopePairRepository.findById(pAmbig.getId())).isPresent();

        // Controlled Round 8 manual adjudication via SUPER_ADMIN endpoint resolves the 2 mixed USER_DIRECT rows
        ObsAccessHistoricalAdjudication adjLeg = adjudicationRepository.findByPairId(pLegacyOrigin.getId()).orElseThrow();
        mockMvc.perform(post("/api/v1/security/access-migration/historical-direct-audit/{pairId}/resolve", pLegacyOrigin.getId())
                        .session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new HistoricalAdjudicationResolveRequest(
                                ObsAccessHistoricalAdjudication.DECISION_RETIRE_PAIR,
                                "R7 test retired legacy-origin pair", adjLeg.getVersion()))))
                .andExpect(status().isOk());
        ObsAccessHistoricalAdjudication adjAmb = adjudicationRepository.findByPairId(pAmbig.getId()).orElseThrow();
        mockMvc.perform(post("/api/v1/security/access-migration/historical-direct-audit/{pairId}/resolve", pAmbig.getId())
                        .session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new HistoricalAdjudicationResolveRequest(
                                ObsAccessHistoricalAdjudication.DECISION_RETIRE_PAIR,
                                "R7 test retired ambiguous pair", adjAmb.getVersion()))))
                .andExpect(status().isOk());

        var afterCleanup = accessMigrationService.auditHistoricalMixedDirectRecords(superPrincipal);
        assertThat(afterCleanup.cutoverBlocked()).isFalse();
        assertThat(afterCleanup.nativeCount()).isEqualTo(1);
        assertThat(afterCleanup.legacyApiOriginCount()).isZero();
        assertThat(afterCleanup.ambiguousCount()).isZero();

        var freshBaseline = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, freshBaseline.batchId());
        var cleanDiff = accessMigrationService.runShadowDiff(superPrincipal, freshBaseline.batchId(), null, null);
        assertThat(cleanDiff.passed()).isTrue();
        var cutover = accessMigrationService.cutover(superPrincipal, freshBaseline.batchId());
        assertThat(cutover.status()).isEqualTo(ObsAccessMigration.STATUS_COMPLETED);
    }

    // -------------------------------------------------------------------------
    // Test 5: Sibling Controllers, revocable Flags, migrateLegacyToRole & Superseded Batch
    // -------------------------------------------------------------------------
    @Test
    void r7_siblingControllerOperationScopeAndTemplateAndMigrateLegacyGuards() throws Exception {
        AuthRole alertInsightA = createCustomRole("R7_S_AIA_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ALERT_WRITE, PermissionCodes.OBS_INSIGHT_READ), Set.of("sys-a"));
        AuthRole logB = createCustomRole("R7_S_LB_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-b"));
        AuthUser crossUser = createUser("r7-s-cross-" + SEQ.incrementAndGet(), Set.of(alertInsightA, logB));
        MockHttpSession crossSession = login(crossUser.getUsername(), TEST_PASS);

        // Alert event belonging to sys-b
        AlertEvent eventB = alertEventRepository.saveAndFlush(AlertEvent.builder()
                .ruleName("R7 Alert B")
                .systemKey("sys-b")
                .fingerprint("r7-fp-" + UUID.randomUUID().toString().substring(0, 12))
                .metricId("RUN-005")
                .severity("WARNING")
                .status("FIRING")
                .triggeredAt(Instant.now())
                .message("sys-b test event")
                .build());

        // Ack / Resolve on sys-b with explicit systemKey=sys-b -> HTTP 403
        mockMvc.perform(post("/api/v1/alerts/events/{id}/ack", eventB.getId())
                        .param("systemKey", "sys-b").session(crossSession).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/alerts/events/{id}/resolve", eventB.getId())
                        .param("systemKey", "sys-b").session(crossSession).with(csrf()))
                .andExpect(status().isForbidden());
        // Ack / Resolve without systemKey -> HTTP 404 anti-enumeration, event remains FIRING
        mockMvc.perform(post("/api/v1/alerts/events/{id}/ack", eventB.getId())
                        .session(crossSession).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(alertEventRepository.findById(eventB.getId()).orElseThrow().getStatus()).isEqualTo("FIRING");

        // All 5 sibling insight controllers: sys-b -> 403, sys-a -> 200
        for (String endpoint : List.of(
                "/api/v1/ai/agent-performance",
                "/api/v1/ai/token-cost",
                "/api/v1/ai/tool-stats",
                "/api/v1/ai/conversion-funnel",
                "/api/v1/invocations")) {
            mockMvc.perform(get(endpoint).param("systemKey", "sys-b").session(crossSession))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(endpoint).param("systemKey", "sys-a").session(crossSession))
                    .andExpect(status().isOk());
        }

        // UserAccessService.migrateLegacyToRole retires LEGACY_API_DIRECT rows & cleans obs_user_system_scope
        AuthRole unscopedLog = createCustomRole("R7_S_UL_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole targetLogA = createCustomRole("R7_S_TLA_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser migUser = createUser("r7-s-mig-" + SEQ.incrementAndGet(), Set.of(unscopedLog));
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);
        grantLegacyApiHttp(sup, migUser.getId(), "sys-a");
        userAccessService.grantUserScopePair(superPrincipal, migUser.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-KEEP"), null);
        assertThat(legacySystemsOf(migUser.getId())).containsExactly("sys-a");

        AuthUser migUserFresh = userRepository.findById(migUser.getId()).orElseThrow();
        userAccessService.migrateLegacyToRole(superPrincipal, migUser.getId(),
                new UserLegacyMigrateToRoleRequest(targetLogA.getCode(), List.of("sys-a"), migUserFresh.getVersion()), null);
        assertThat(legacySystemsOf(migUser.getId())).isEmpty();
        assertThat(sourcesForPair(migUser.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceKind)
                .containsExactlyInAnyOrder(PairedAccessService.SOURCE_ROLE, ObsUserScopePair.SOURCE_USER_DIRECT);

        // AccessSourceDto.revocable: SUPER_ADMIN sees true on USER_DIRECT/LEGACY_API_DIRECT & false on ROLE;
        // read-only admin sees false on ALL sources.
        grantLegacyApiHttp(sup, migUser.getId(), "sys-b");
        UserEffectiveAccessResponse superView = userAccessService.getEffectiveAccess(superPrincipal, migUser.getId());
        assertThat(findSource(superView, PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_USER_DIRECT).revocable()).isTrue();
        assertThat(findSource(superView, PermissionCodes.OBS_LOG_READ, "sys-a", PairedAccessService.SOURCE_ROLE).revocable()).isFalse();
        assertThat(findSource(superView, PermissionCodes.OBS_LOG_READ, "sys-b", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT).revocable()).isTrue();

        AuthRole readOnlyRole = createCustomRole("R7_S_RO_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_USER_READ), Set.of("sys-a", "sys-b"));
        AuthUser readOnlyAdmin = createUser("r7-s-ro-" + SEQ.incrementAndGet(), Set.of(readOnlyRole));
        UserEffectiveAccessResponse roView = userAccessService.getEffectiveAccess(CurrentUserPrincipal.from(readOnlyAdmin), migUser.getId());
        assertThat(roView.effectivePairs()).isNotEmpty();
        assertThat(roView.effectivePairs().stream()
                .flatMap(e -> e.sources().stream())
                .anyMatch(AccessSourceDto::revocable)).isFalse();

        // AccessMigrationService: cutover marks superseded interleaved batch ABANDONED
        AuthUser histUser = createUser("r7-s-hb-" + SEQ.incrementAndGet(), Set.of(unscopedLog));
        legacyGrantRow(histUser.getId(), "sys-c");
        var batch1 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, batch1.batchId());
        var batch2 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, batch2.batchId());
        assertThat(accessMigrationService.runShadowDiff(superPrincipal, batch2.batchId(), null, null).passed()).isTrue();
        accessMigrationService.cutover(superPrincipal, batch2.batchId());

        assertThat(accessMigrationRepository.findById(batch2.batchId()).orElseThrow().getStatus())
                .isEqualTo(ObsAccessMigration.STATUS_COMPLETED);
        assertThat(accessMigrationRepository.findById(batch1.batchId()).orElseThrow().getStatus())
                .isEqualTo(ObsAccessMigration.STATUS_ABANDONED);
    }

    // -------------------------------------------------------------------------
    // Test 6: Concurrent Access Revision Bumps Never Lose an Increment
    // -------------------------------------------------------------------------
    @Test
    void r7_concurrentAccessRevisionBumpsNeverLoseIncrement() throws Exception {
        long start = accessRevisionService.currentAccessRevision();
        int threads = 2;
        int bumpsPerThread = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Long> observed = new CopyOnWriteArrayList<>();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final String actor = "r7-bump-" + t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(ex);
                    }
                    for (int i = 0; i < bumpsPerThread; i++) {
                        observed.add(accessRevisionService.bumpAccessRevision(actor));
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        long end = accessRevisionService.currentAccessRevision();
        assertThat(end).isEqualTo(start + (long) threads * bumpsPerThread);
        assertThat(observed).hasSize(threads * bumpsPerThread);
        assertThat(Set.copyOf(observed)).hasSize(threads * bumpsPerThread);
    }

    // -------------------------------------------------------------------------
    // Verification Helpers
    // -------------------------------------------------------------------------
    private void assertAllUsersMatchModel(IndependentAuthReferenceModel model,
                                          List<AuthUser> users,
                                          String stepLabel) throws Exception {
        for (AuthUser u : users) {
            AuthUser fresh = userRepository.findById(u.getId()).orElseThrow();
            UserEffectiveAccessResponse actual = userAccessService.getEffectiveAccess(superPrincipal, u.getId());
            Map<PairKey, List<ExpectedSource>> expected = model.computeEffective(u.getId(), true);

            Map<PairKey, List<ExpectedSource>> actualMap = new TreeMap<>();
            for (UserEffectiveAccessResponse.EffectivePairEntry entry : actual.effectivePairs()) {
                PairKey key = new PairKey(entry.permissionCode(), entry.systemKey());
                List<ExpectedSource> sources = entry.sources().stream()
                        .map(s -> new ExpectedSource(s.sourceKind(), s.sourceId(), s.sourceRoleId(),
                                s.sourceRoleCode(), s.approvalRef(), s.revocable()))
                        .sorted()
                        .toList();
                actualMap.put(key, sources);
            }
            assertThat(actualMap)
                    .as("[%s] effective pairs/sources/revocable mismatch for %s", stepLabel, u.getUsername())
                    .isEqualTo(expected);

            CurrentUserPrincipal p = CurrentUserPrincipal.from(fresh);
            assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ))
                    .as("[%s] visibleSystemKeys(LOG) mismatch for %s", stepLabel, u.getUsername())
                    .isEqualTo(model.systemsFor(u.getId(), PermissionCodes.OBS_LOG_READ));
            assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ))
                    .as("[%s] visibleSystemKeys(METRICS) mismatch for %s", stepLabel, u.getUsername())
                    .isEqualTo(model.systemsFor(u.getId(), PermissionCodes.OBS_METRICS_READ));

            assertThat(legacySystemsOf(u.getId()))
                    .as("[%s] obs_user_system_scope mismatch for %s", stepLabel, u.getUsername())
                    .isEqualTo(model.legacySystemKeys(u.getId()));

            // Real HTTP GET /api/v1/logs?systemKey=... verification for every registered system
            MockHttpSession session = login(u.getUsername(), TEST_PASS);
            Set<String> expectedLogSystems = model.systemsFor(u.getId(), PermissionCodes.OBS_LOG_READ);
            for (String sys : List.of("sys-a", "sys-b", "sys-c")) {
                int expectedStatus = expectedLogSystems.contains(sys) ? 200 : 403;
                mockMvc.perform(get("/api/v1/logs").param("systemKey", sys).session(session))
                        .andExpect(result -> assertThat(result.getResponse().getStatus())
                                .as("[%s] GET /api/v1/logs?systemKey=%s for %s", stepLabel, sys, u.getUsername())
                                .isEqualTo(expectedStatus));
            }
        }
    }

    private void grantLegacyApiHttp(MockHttpSession superSession, Long userId, String systemKey) throws Exception {
        mockMvc.perform(post("/api/v1/admin/system-scope").session(superSession).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("userId", userId, "systemKey", systemKey))))
                .andExpect(status().isOk());
    }

    private String captureActiveSourceId(Long userId, String perm, String systemKey, String sourceKind) {
        return userScopePairRepository
                .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndStatus(
                        userId, systemKey, perm, sourceKind, ObsUserScopePair.STATUS_ACTIVE)
                .stream()
                .map(ObsUserScopePair::getSourceId)
                .findFirst()
                .orElseThrow();
    }

    private Map<String, String> captureActiveSourceIds(Long userId, String systemKey, String sourceKind) {
        Map<String, String> ids = new LinkedHashMap<>();
        for (ObsUserScopePair pair : userScopePairRepository.findByUserIdAndSystemKeyAndStatus(
                userId, systemKey, ObsUserScopePair.STATUS_ACTIVE)) {
            if (sourceKind.equals(pair.getSourceKind())) {
                ids.put(pair.getPermissionCode(), pair.getSourceId());
            }
        }
        return ids;
    }

    private List<AccessSourceDto> sourcesForPair(Long userId, String permissionCode, String systemKey) {
        return userAccessService.getEffectiveAccess(superPrincipal, userId).effectivePairs().stream()
                .filter(e -> permissionCode.equals(e.permissionCode()) && systemKey.equals(e.systemKey()))
                .flatMap(e -> e.sources().stream())
                .toList();
    }

    private AccessSourceDto findSource(UserEffectiveAccessResponse view, String perm, String sys, String sourceKind) {
        return view.effectivePairs().stream()
                .filter(e -> perm.equals(e.permissionCode()) && sys.equals(e.systemKey()))
                .flatMap(e -> e.sources().stream())
                .filter(s -> sourceKind.equals(s.sourceKind()))
                .findFirst()
                .orElseThrow();
    }

    private Set<String> legacySystemsOf(Long userId) {
        return userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .map(ObsUserSystemScope::getSystemKey)
                .filter(k -> k != null && !SystemScopeBootstrap.SEEDED_MARKER.equals(k))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private long countAuditActions(String action) {
        return auditRepository.findAll().stream()
                .filter(e -> action.equals(e.getAction()))
                .count();
    }

    private void ensureSystem(String key, String displayName, String status) {
        if (systemRepository.findById(key).isEmpty()) {
            ObsSystem sys = new ObsSystem();
            sys.setSystemKey(key);
            sys.setDisplayName(displayName);
            sys.setStatus(status);
            sys.setMappingProfile("legacy-default-v1");
            sys.setResourceServiceNames("[]");
            sys.setCreatedAt(Instant.now());
            sys.setUpdatedAt(Instant.now());
            systemRepository.saveAndFlush(sys);
        }
    }

    private void ensureMigrationReady() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM obs_migration_state WHERE migration_key = 'session-identity-v1'", Integer.class);
        if (count == null || count == 0) {
            jdbcTemplate.update(
                    "INSERT INTO obs_migration_state (migration_key, batch_id, state, started_at, completed_at) "
                            + "VALUES ('session-identity-v1', 'r7-ready', 'COMPLETED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        } else {
            jdbcTemplate.update(
                    "UPDATE obs_migration_state SET state = 'COMPLETED' WHERE migration_key = 'session-identity-v1'");
        }
    }

    private AuthRole createCustomRole(String code, Set<String> permCodes, Set<String> systemKeys) {
        RoleResponse created = roleAdminService.createRole(superPrincipal,
                new RoleCreateRequest(code, code, "R7 test role", List.copyOf(permCodes), List.copyOf(systemKeys)), null);
        return roleRepository.findById(created.id()).orElseThrow();
    }

    private AuthUser createUser(String username, Set<AuthRole> roles) {
        Instant now = Instant.now();
        return userRepository.saveAndFlush(AuthUser.builder()
                .username(username)
                .displayName(username)
                .passwordHash(passwordEncoder.encode(TEST_PASS))
                .enabled(true)
                .mustChangePassword(false)
                .failedAttempts(0)
                .passwordChangedAt(now)
                .authVersion(0)
                .createdAt(now)
                .updatedAt(now)
                .roles(new LinkedHashSet<>(roles))
                .build());
    }

    private ObsUserSystemScope legacyGrantRow(Long userId, String systemKey) {
        return userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(userId).stream()
                .filter(row -> systemKey.equals(row.getSystemKey()))
                .findFirst()
                .orElseGet(() -> userSystemScopeRepository.saveAndFlush(ObsUserSystemScope.builder()
                        .userId(userId)
                        .systemKey(systemKey)
                        .grantedBy("legacy-test")
                        .createdAt(Instant.now())
                        .build()));
    }

    private MockHttpSession login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    // -------------------------------------------------------------------------
    // Completely Standalone Pure-Java Authorization Reference Model
    // (ZERO calls to PairedAccessService, SystemScopeService, or UserAccessService)
    // -------------------------------------------------------------------------
    private record PairKey(String permissionCode, String systemKey) implements Comparable<PairKey> {
        private static final Comparator<PairKey> CMP = Comparator
                .comparing(PairKey::permissionCode)
                .thenComparing(PairKey::systemKey);

        @Override
        public int compareTo(PairKey other) {
            return CMP.compare(this, other);
        }
    }

    private record ExpectedSource(String sourceKind, String sourceId, Long sourceRoleId,
                                  String sourceRoleCode, String approvalRef, boolean revocable)
            implements Comparable<ExpectedSource> {
        private static final Comparator<ExpectedSource> CMP = Comparator
                .comparing(ExpectedSource::sourceKind, Comparator.nullsLast(String::compareTo))
                .thenComparing(ExpectedSource::sourceId, Comparator.nullsLast(String::compareTo))
                .thenComparing(ExpectedSource::sourceRoleId, Comparator.nullsLast(Long::compareTo))
                .thenComparing(ExpectedSource::sourceRoleCode, Comparator.nullsLast(String::compareTo))
                .thenComparing(ExpectedSource::approvalRef, Comparator.nullsLast(String::compareTo))
                .thenComparing(ExpectedSource::revocable);

        @Override
        public int compareTo(ExpectedSource other) {
            return CMP.compare(this, other);
        }
    }

    private static final class IndependentAuthReferenceModel {
        private static final String SRC_ROLE = "ROLE";
        private static final String SRC_USER_DIRECT = "USER_DIRECT";
        private static final String SRC_LEGACY_API_DIRECT = "LEGACY_API_DIRECT";
        private static final String SRC_LEGACY_COMPAT = "LEGACY_COMPAT";
        private static final String SRC_LEGACY_UNMIGRATED = "LEGACY_UNMIGRATED";
        private static final String STATUS_ACTIVE = "ACTIVE";
        private static final String STATUS_REVOKED = "REVOKED";

        private record RoleDef(long id, String code, Set<String> perms, Set<String> systems) {}
        private record LegacyRow(long userId, String systemKey, long rowId) {}
        private static final class UserDef {
            final long id;
            final String username;
            final boolean enabled;
            Set<Long> roleIds;

            UserDef(long id, String username, boolean enabled, Set<Long> roleIds) {
                this.id = id;
                this.username = username;
                this.enabled = enabled;
                this.roleIds = new LinkedHashSet<>(roleIds);
            }
        }
        private static final class PairRow {
            final long userId;
            final String perm;
            final String systemKey;
            final String sourceKind;
            final String sourceId;
            final long sourceRoleId;
            String approvalRef;
            String status;

            PairRow(long userId, String perm, String systemKey, String sourceKind,
                    String sourceId, long sourceRoleId, String approvalRef, String status) {
                this.userId = userId;
                this.perm = perm;
                this.systemKey = systemKey;
                this.sourceKind = sourceKind;
                this.sourceId = sourceId;
                this.sourceRoleId = sourceRoleId;
                this.approvalRef = approvalRef;
                this.status = status;
            }
        }

        private final Set<String> activeSystems;
        private boolean migrationCompleted = false;
        private final Map<Long, RoleDef> roles = new LinkedHashMap<>();
        private final Map<Long, UserDef> users = new LinkedHashMap<>();
        private final List<PairRow> pairRows = new ArrayList<>();
        private final List<LegacyRow> legacyRows = new ArrayList<>();

        IndependentAuthReferenceModel(Set<String> activeSystems) {
            this.activeSystems = new TreeSet<>(activeSystems);
        }

        void registerRole(long id, String code, Set<String> perms, Set<String> systems) {
            roles.put(id, new RoleDef(id, code, new TreeSet<>(perms), new TreeSet<>(systems)));
        }

        void registerUser(long id, String username, boolean enabled, Set<Long> roleIds) {
            users.put(id, new UserDef(id, username, enabled, roleIds));
        }

        void replaceUserRoles(long userId, Set<Long> nextRoleIds) {
            users.get(userId).roleIds = new LinkedHashSet<>(nextRoleIds);
        }

        void addPre87LegacyScope(long userId, String systemKey, long rowId) {
            if (legacyRows.stream().noneMatch(r -> r.userId == userId && r.systemKey.equals(systemKey))) {
                legacyRows.add(new LegacyRow(userId, systemKey, rowId));
            }
        }

        void grantLegacyApi(long userId, String systemKey, Map<String, String> instanceSourceIdsByPerm) {
            UserDef u = users.get(userId);
            Set<String> userPerms = permissionsOf(u);
            boolean hasRoleScope = u.roleIds.stream().anyMatch(rid -> !roles.get(rid).systems().isEmpty());
            if (!migrationCompleted && !hasRoleScope) {
                LegacyRow existing = legacyRows.stream()
                        .filter(r -> r.userId == userId && r.systemKey.equals(systemKey))
                        .findFirst().orElse(null);
                if (existing != null) {
                    boolean hasManagedLegacy = pairRows.stream().anyMatch(p ->
                            p.userId == userId && p.systemKey.equals(systemKey)
                                    && (SRC_LEGACY_COMPAT.equals(p.sourceKind) || SRC_LEGACY_API_DIRECT.equals(p.sourceKind)));
                    if (!hasManagedLegacy) {
                        for (long rid : u.roleIds) {
                            RoleDef r = roles.get(rid);
                            for (String perm : r.perms()) {
                                String histSrc = "hist-legacy:" + existing.rowId + ":r" + rid + ":" + perm;
                                upsertPair(userId, perm, systemKey, SRC_LEGACY_COMPAT, histSrc, rid, null);
                            }
                        }
                    }
                }
            }
            for (String perm : userPerms) {
                String srcId = instanceSourceIdsByPerm.get(perm);
                if (srcId == null) {
                    throw new IllegalStateException("Missing instance sourceId for " + perm + " on " + systemKey);
                }
                upsertPair(userId, perm, systemKey, SRC_LEGACY_API_DIRECT, srcId, 0L, null);
            }
            if (!migrationCompleted && legacyRows.stream().noneMatch(r -> r.userId == userId && r.systemKey.equals(systemKey))) {
                legacyRows.add(new LegacyRow(userId, systemKey, -1L));
            }
        }

        void grantUserDirect(long userId, String perm, String systemKey, String instanceSourceId, String approvalRef) {
            upsertPair(userId, perm, systemKey, SRC_USER_DIRECT, instanceSourceId, 0L, approvalRef);
        }

        void revokePair(long userId, String perm, String systemKey, String sourceKind, String sourceId) {
            List<PairRow> matched = pairRows.stream()
                    .filter(p -> p.userId == userId && p.perm.equals(perm) && p.systemKey.equals(systemKey)
                            && STATUS_ACTIVE.equals(p.status)
                            && p.sourceKind.equals(sourceKind)
                            && (sourceId == null || p.sourceId.equals(sourceId)))
                    .toList();
            if (matched.size() != 1) {
                throw new IllegalStateException("Expected 1 match for revoke, got " + matched.size());
            }
            PairRow target = matched.get(0);
            target.status = STATUS_REVOKED;
            if (!migrationCompleted && (SRC_LEGACY_COMPAT.equals(sourceKind) || SRC_LEGACY_API_DIRECT.equals(sourceKind))) {
                boolean anyRemainingLegacyOwned = pairRows.stream().anyMatch(p ->
                        p.userId == userId && p.systemKey.equals(systemKey) && STATUS_ACTIVE.equals(p.status)
                                && (SRC_LEGACY_COMPAT.equals(p.sourceKind) || SRC_LEGACY_API_DIRECT.equals(p.sourceKind)));
                if (!anyRemainingLegacyOwned) {
                    legacyRows.removeIf(r -> r.userId == userId && r.systemKey.equals(systemKey));
                }
            }
        }

        void completeMigration(String batchId) {
            String prefix = "mig:" + batchId + ":";
            for (UserDef u : users.values()) {
                if (!u.enabled) {
                    continue;
                }
                Map<PairKey, List<ExpectedSource>> before = computeEffective(u.id, false);
                for (LegacyRow leg : new ArrayList<>(legacyRows)) {
                    if (leg.userId != u.id) {
                        continue;
                    }
                    for (long rid : u.roleIds) {
                        RoleDef r = roles.get(rid);
                        for (String perm : r.perms()) {
                            List<ExpectedSource> srcs = before.getOrDefault(new PairKey(perm, leg.systemKey), List.of());
                            boolean fromUnmigrated = srcs.stream().anyMatch(s -> SRC_LEGACY_UNMIGRATED.equals(s.sourceKind()));
                            if (fromUnmigrated) {
                                String srcId = prefix + "legacy:" + leg.rowId + ":r" + rid + ":" + perm;
                                upsertPair(u.id, perm, leg.systemKey, SRC_LEGACY_COMPAT, srcId, rid, null);
                            }
                        }
                    }
                }
            }
            migrationCompleted = true;
        }

        Set<String> legacySystemKeys(long userId) {
            return legacyRows.stream()
                    .filter(r -> r.userId == userId)
                    .map(LegacyRow::systemKey)
                    .collect(Collectors.toCollection(TreeSet::new));
        }

        Set<String> systemsFor(long userId, String perm) {
            return computeEffective(userId, false).keySet().stream()
                    .filter(k -> k.permissionCode().equals(perm))
                    .map(PairKey::systemKey)
                    .collect(Collectors.toCollection(TreeSet::new));
        }

        Map<PairKey, List<ExpectedSource>> computeEffective(long userId, boolean actorCanRevokeAll) {
            UserDef u = users.get(userId);
            if (u == null || !u.enabled) {
                return Map.of();
            }
            Set<String> userPerms = permissionsOf(u);
            Map<PairKey, List<ExpectedSource>> result = new TreeMap<>();
            boolean hasRoleScope = false;

            // 1. Role-scoped grants
            for (long rid : u.roleIds) {
                RoleDef r = roles.get(rid);
                if (!r.systems().isEmpty()) {
                    hasRoleScope = true;
                }
                for (String sys : r.systems()) {
                    if (!activeSystems.contains(sys)) {
                        continue;
                    }
                    for (String perm : r.perms()) {
                        result.computeIfAbsent(new PairKey(perm, sys), k -> new ArrayList<>())
                                .add(new ExpectedSource(SRC_ROLE, String.valueOf(r.id()), r.id(), r.code(), null, false));
                    }
                }
            }

            // 2. Active user scope pairs (USER_DIRECT, LEGACY_API_DIRECT, LEGACY_COMPAT)
            Set<String> currentLegacy = legacySystemKeys(userId);
            Set<String> managedLegacySystems = new TreeSet<>();
            for (PairRow p : pairRows) {
                if (p.userId != userId) {
                    continue;
                }
                if (SRC_LEGACY_COMPAT.equals(p.sourceKind) || SRC_LEGACY_API_DIRECT.equals(p.sourceKind)) {
                    managedLegacySystems.add(p.systemKey);
                }
                if (!STATUS_ACTIVE.equals(p.status)
                        || !activeSystems.contains(p.systemKey)
                        || !userPerms.contains(p.perm)) {
                    continue;
                }
                if (SRC_LEGACY_COMPAT.equals(p.sourceKind)) {
                    if (!currentLegacy.contains(p.systemKey)) {
                        continue;
                    }
                    RoleDef r = roles.get(p.sourceRoleId);
                    if (r == null || !u.roleIds.contains(r.id()) || !r.perms().contains(p.perm)) {
                        continue;
                    }
                    result.computeIfAbsent(new PairKey(p.perm, p.systemKey), k -> new ArrayList<>())
                            .add(new ExpectedSource(SRC_LEGACY_COMPAT, p.sourceId, r.id(), r.code(), p.approvalRef, actorCanRevokeAll));
                } else {
                    result.computeIfAbsent(new PairKey(p.perm, p.systemKey), k -> new ArrayList<>())
                            .add(new ExpectedSource(p.sourceKind, p.sourceId, 0L, null, p.approvalRef, actorCanRevokeAll));
                }
            }

            // 3. Pre-migration fallback ONLY if not migrated, no role scope, and no paired-managed legacy row
            if (!migrationCompleted && !hasRoleScope) {
                for (String sys : currentLegacy) {
                    if (!activeSystems.contains(sys) || managedLegacySystems.contains(sys)) {
                        continue;
                    }
                    String srcId = "legacy:" + userId + ":" + sys;
                    for (String perm : userPerms) {
                        result.computeIfAbsent(new PairKey(perm, sys), k -> new ArrayList<>())
                                .add(new ExpectedSource(SRC_LEGACY_UNMIGRATED, srcId, 0L, null, null, false));
                    }
                }
            }

            Map<PairKey, List<ExpectedSource>> sorted = new TreeMap<>();
            for (Map.Entry<PairKey, List<ExpectedSource>> entry : result.entrySet()) {
                List<ExpectedSource> list = new ArrayList<>(entry.getValue());
                list.sort(Comparator.naturalOrder());
                sorted.put(entry.getKey(), list);
            }
            return sorted;
        }

        private Set<String> permissionsOf(UserDef u) {
            Set<String> perms = new TreeSet<>();
            for (long rid : u.roleIds) {
                perms.addAll(roles.get(rid).perms());
            }
            return perms;
        }

        private void upsertPair(long userId, String perm, String systemKey, String sourceKind,
                                String sourceId, long sourceRoleId, String approvalRef) {
            PairRow existing = pairRows.stream()
                    .filter(p -> p.userId == userId && p.perm.equals(perm) && p.systemKey.equals(systemKey)
                            && p.sourceKind.equals(sourceKind) && p.sourceId.equals(sourceId)
                            && p.sourceRoleId == sourceRoleId)
                    .findFirst().orElse(null);
            if (existing == null) {
                pairRows.add(new PairRow(userId, perm, systemKey, sourceKind, sourceId, sourceRoleId, approvalRef, STATUS_ACTIVE));
            } else {
                existing.status = STATUS_ACTIVE;
                existing.approvalRef = approvalRef;
            }
        }
    }

    @Test void seventhReviewUnresolvedMixedRecordCannotBeClearedByFreshGrant() throws Exception {
        var role=createCustomRole("S7H_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-b"));
        var user=createUser("s7-h-"+SEQ.incrementAndGet(),Set.of(role));
        userAccessService.grantUserScopePair(superPrincipal,user.getId(),
            new UserScopePairRequest(PermissionCodes.OBS_LOG_READ,"sys-a","CHG-HIST"),null);
        legacyGrantRow(user.getId(),"sys-a");
        auditService.record(superPrincipal,"SYSTEM_SCOPE_GRANT","USER_SYSTEM_SCOPE",String.valueOf(user.getId()),"SUCCESS",Map.of("systemKey","sys-a"),null);
        var before=accessMigrationService.auditHistoricalMixedDirectRecords(superPrincipal);
        assertThat(before.cutoverBlocked()).isTrue();
        grantLegacyApiHttp(login(BOOTSTRAP_USER,BOOTSTRAP_PASS),user.getId(),"sys-a");
        var after=accessMigrationService.auditHistoricalMixedDirectRecords(superPrincipal);
        System.out.println("S7 unresolved before="+before.cutoverBlocked()+" after="+after.cutoverBlocked()+" classification="+after.entries().get(0).classification());
        assertThat(after.cutoverBlocked()).as("fresh API grant is not manual adjudication of the previous mixed record").isTrue();
    }
}
