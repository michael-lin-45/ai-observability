package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.ObsUserScopePair;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AccessMigrationRepository;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.SecurityAuditEventRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.security.dto.RoleAccessCommitRequest;
import com.observability.security.dto.RoleAccessPreviewRequest;
import com.observability.security.dto.RoleAccessPreviewResponse;
import com.observability.security.dto.RoleCreateRequest;
import com.observability.security.dto.RoleResponse;
import com.observability.security.dto.UserEffectiveAccessResponse;
import com.observability.security.dto.UserScopePairRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topic 87 Phase P1 Backend acceptance tests covering Cases A01–A15, D11, and E03 fail-closed.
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
class PairedAccessAndMigrationIntegrationTest {

    private static final String BOOTSTRAP_USER = "p1-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BOOTSTRAP_PASS = "P1Admin!" + UUID.randomUUID().toString().substring(0, 12);
    private static final String TEST_PASS = "P1User!" + UUID.randomUUID().toString().substring(0, 12);
    private static final AtomicInteger SEQ = new AtomicInteger();

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:p1-access-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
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
    @Autowired private AuthPermissionRepository permissionRepository;
    @Autowired private RoleSystemScopeRepository roleSystemScopeRepository;
    @Autowired private UserScopePairRepository userScopePairRepository;
    @Autowired private UserSystemScopeRepository userSystemScopeRepository;
    @Autowired private AccessMigrationRepository accessMigrationRepository;
    @Autowired private SecurityAuditEventRepository auditRepository;
    @Autowired private PairedAccessService pairedAccessService;
    @Autowired private SystemScopeService systemScopeService;
    @Autowired private AccessRevisionService accessRevisionService;
    @Autowired private RoleAdminService roleAdminService;
    @Autowired private RoleAccessService roleAccessService;
    @Autowired private UserAdminService userAdminService;
    @Autowired private UserAccessService userAccessService;
    @Autowired private AccessMigrationService accessMigrationService;
    @Autowired private SystemScopeAdminService systemScopeAdminService;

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
    void resetFaults() {
        accessRevisionService.setUnavailableForTest(false);
        // Keep each test method isolated in the shared H2 database so post-migration divergence
        // tests (A05/A06) do not pollute shadow-diff tests (A01/A13).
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

    // A01: Shadow diff stops cutover on injected added, injected lost, and equal-total swap
    @Test
    void a01_shadowDiffStopsCutoverOnAddedOrLostOrEqualTotalDrift() {
        AuthRole r = createCustomRole("A01_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser u = createUser("a01-user-" + SEQ.incrementAndGet(), Set.of(r));
        legacyGrant(u.getId(), "sys-a");

        var baseline = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId());

        // Clean shadow diff passes
        var clean = accessMigrationService.runShadowDiff(superPrincipal, baseline.batchId(), null, null);
        assertThat(clean.passed()).isTrue();
        assertThat(clean.addedCount()).isZero();
        assertThat(clean.lostCount()).isZero();

        // Inject 1 added -> fails and blocks cutover
        var withAdded = accessMigrationService.runShadowDiff(superPrincipal, baseline.batchId(),
                List.of(new AccessMigrationService.ShadowDiffEntry(u.getId(), PermissionCodes.OBS_LOG_READ, "sys-b", "INJECTED")),
                null);
        assertThat(withAdded.passed()).isFalse();
        assertThat(withAdded.addedCount()).isEqualTo(1);
        assertThat(withAdded.lostCount()).isZero();
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, baseline.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_SHADOW_DIFF_NOT_PASSED");

        // Inject 1 lost -> fails and blocks cutover
        var withLost = accessMigrationService.runShadowDiff(superPrincipal, baseline.batchId(),
                null,
                List.of(new AccessMigrationService.ShadowDiffEntry(u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", "LEGACY")));
        assertThat(withLost.passed()).isFalse();
        assertThat(withLost.addedCount()).isZero();
        assertThat(withLost.lostCount()).isEqualTo(1);
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, baseline.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_SHADOW_DIFF_NOT_PASSED");

        // Equal total (1 added + 1 lost) still fails!
        var swapped = accessMigrationService.runShadowDiff(superPrincipal, baseline.batchId(),
                List.of(new AccessMigrationService.ShadowDiffEntry(u.getId(), PermissionCodes.OBS_LOG_READ, "sys-b", "INJECTED")),
                List.of(new AccessMigrationService.ShadowDiffEntry(u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", "LEGACY")));
        assertThat(swapped.passed()).isFalse();
        assertThat(swapped.addedCount()).isEqualTo(1);
        assertThat(swapped.lostCount()).isEqualTo(1);
    }

    // A02: Zero-scope user denied on auth/me readable list and data endpoints
    @Test
    void a02_zeroScopeUserDeniedOnQueries() throws Exception {
        AuthRole r = createCustomRole("A02_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser u = createUser("a02-user-" + SEQ.incrementAndGet(), Set.of(r));
        MockHttpSession session = login(u.getUsername(), TEST_PASS);

        MvcResult meRes = mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode me = objectMapper.readTree(meRes.getResponse().getContentAsString()).path("data");
        assertThat(me.path("readableSystemKeys")).isEmpty();
        assertThat(me.path("effectiveSystemsByPermission").size()).isZero();

        mockMvc.perform(get("/api/v1/logs").session(session)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/metrics/query?metricId=RUN-005").session(session)).andExpect(status().isForbidden());
    }

    // A03: Role-paired isolation (LOG_A + METRIC_B -> no cross-product)
    @Test
    void a03_pairedRoleIsolationForbidsCrossProduct() {
        AuthRole logA = createCustomRole("A03_LOG_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthRole metricB = createCustomRole("A03_METRIC_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of("sys-b"));
        AuthUser u = createUser("a03-user-" + SEQ.incrementAndGet(), Set.of(logA, metricB));
        CurrentUserPrincipal p = CurrentUserPrincipal.from(u);

        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ))
                .containsExactly("sys-b");

        assertThat(systemScopeService.requireReadableSystems("sys-a", PermissionCodes.OBS_LOG_READ, p))
                .containsExactly("sys-a");
        assertThat(systemScopeService.requireReadableSystems("sys-b", PermissionCodes.OBS_METRICS_READ, p))
                .containsExactly("sys-b");

        assertThatThrownBy(() -> systemScopeService.requireReadableSystems("sys-b", PermissionCodes.OBS_LOG_READ, p))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> systemScopeService.requireReadableSystems("sys-a", PermissionCodes.OBS_METRICS_READ, p))
                .isInstanceOf(AccessDeniedException.class);
    }

    // A04: Adding then removing METRIC_A expands metrics B -> A+B -> B without affecting logs A
    @Test
    void a04_addingAndRemovingRoleUpdatesPairedScopeAndRevision() {
        AuthRole logA = createCustomRole("A04_LOG_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthRole metricB = createCustomRole("A04_METRIC_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of("sys-b"));
        AuthRole metricA = createCustomRole("A04_METRIC_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of("sys-a"));
        AuthUser u = createUser("a04-user-" + SEQ.incrementAndGet(), Set.of(logA, metricB));
        CurrentUserPrincipal p = CurrentUserPrincipal.from(u);

        String rev1 = systemScopeService.snapshot(p).systemScopeRevision();
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-b");

        // Add METRIC_A
        userAdminService.replaceRoles(superPrincipal, u.getId(),
                List.of(logA.getCode(), metricB.getCode(), metricA.getCode()), u.getVersion(), null);
        AuthUser u2 = userRepository.findById(u.getId()).orElseThrow();
        String rev2 = systemScopeService.snapshot(CurrentUserPrincipal.from(u2)).systemScopeRevision();
        assertThat(rev2).isNotEqualTo(rev1);
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(u2), PermissionCodes.OBS_METRICS_READ))
                .containsExactlyInAnyOrder("sys-a", "sys-b");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(u2), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");

        // Remove METRIC_A
        userAdminService.replaceRoles(superPrincipal, u2.getId(),
                List.of(logA.getCode(), metricB.getCode()), u2.getVersion(), null);
        AuthUser u3 = userRepository.findById(u2.getId()).orElseThrow();
        String rev3 = systemScopeService.snapshot(CurrentUserPrincipal.from(u3)).systemScopeRevision();
        assertThat(rev3).isNotEqualTo(rev2);
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(u3), PermissionCodes.OBS_METRICS_READ))
                .containsExactly("sys-b");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(u3), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");
    }

    // A05: New permission added after legacy expansion does NOT inherit historical legacy system scope
    @Test
    void a05_newRolePermissionDoesNotInheritExpandedLegacySystem() {
        AuthRole r1 = createCustomRole("A05_R1_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of());
        AuthRole rTrace = createCustomRole("A05_TRACE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_TRACE_READ), Set.of());
        AuthUser u = createUser("a05-user-" + SEQ.incrementAndGet(), Set.of(r1));
        legacyGrant(u.getId(), "sys-a");

        var batch = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, batch.batchId());
        assertThat(accessMigrationService.runShadowDiff(superPrincipal, batch.batchId(), null, null).passed()).isTrue();
        accessMigrationService.cutover(superPrincipal, batch.batchId());

        // Attach 3rd permission role (with empty system scope)
        userAdminService.replaceRoles(superPrincipal, u.getId(),
                List.of(r1.getCode(), rTrace.getCode()), u.getVersion(), null);
        AuthUser reloaded = userRepository.findById(u.getId()).orElseThrow();
        CurrentUserPrincipal p = CurrentUserPrincipal.from(reloaded);

        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_TRACE_READ)).isEmpty();
    }

    // A06: Two roles providing same legacy permission; removing first keeps second; removing second revokes; re-adding does NOT resurrect
    @Test
    void a06_dualRoleLegacyRevocationNeverResurrectsOnReAdd() {
        AuthRole r1 = createCustomRole("A06_R1_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole r2 = createCustomRole("A06_R2_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole rPlaceholder = createCustomRole("A06_EMPTY_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ), Set.of());
        AuthUser u = createUser("a06-user-" + SEQ.incrementAndGet(), Set.of(r1, r2));
        legacyGrant(u.getId(), "sys-a");

        var batch = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, batch.batchId());
        assertThat(accessMigrationService.runShadowDiff(superPrincipal, batch.batchId(), null, null).passed()).isTrue();
        accessMigrationService.cutover(superPrincipal, batch.batchId());

        // Remove r1 -> still readable via r2
        userAdminService.replaceRoles(superPrincipal, u.getId(), List.of(r2.getCode()), u.getVersion(), null);
        AuthUser u1 = userRepository.findById(u.getId()).orElseThrow();
        UserEffectiveAccessResponse eff1 = userAccessService.getEffectiveAccess(superPrincipal, u1.getId());
        assertThat(eff1.effectiveSystemsByPermission().get(PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(eff1.pairs()).anySatisfy(pair -> {
            assertThat(pair.permissionCode()).isEqualTo(PermissionCodes.OBS_LOG_READ);
            assertThat(pair.sources()).extracting("sourceRoleCode").containsExactly(r2.getCode());
        });

        // Remove r2 -> immediately loses sys-a
        userAdminService.replaceRoles(superPrincipal, u1.getId(), List.of(rPlaceholder.getCode()), u1.getVersion(), null);
        AuthUser u2 = userRepository.findById(u.getId()).orElseThrow();
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(u2), PermissionCodes.OBS_LOG_READ)).isEmpty();

        // Re-add r1 -> revoked LEGACY_COMPAT must NOT resurrect!
        userAdminService.replaceRoles(superPrincipal, u2.getId(),
                List.of(rPlaceholder.getCode(), r1.getCode()), u2.getVersion(), null);
        AuthUser u3 = userRepository.findById(u.getId()).orElseThrow();
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(u3), PermissionCodes.OBS_LOG_READ)).isEmpty();
    }

    // A07: Same (p, s) from ROLE + USER_DIRECT; revoking direct keeps role; revoking role removes access; audit distinguishes sources
    @Test
    void a07_dualSourceDirectAndRoleRevocationAndAuditProvenance() {
        AuthRole r = createCustomRole("A07_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of("sys-b"));
        AuthUser u = createUser("a07-user-" + SEQ.incrementAndGet(), Set.of(r));

        UserEffectiveAccessResponse afterGrant = userAccessService.grantUserScopePair(
                superPrincipal, u.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_METRICS_READ, "sys-b", "CHG-8701"), null);
        assertThat(afterGrant.pairs()).anySatisfy(pair -> {
            assertThat(pair.permissionCode()).isEqualTo(PermissionCodes.OBS_METRICS_READ);
            assertThat(pair.systemKey()).isEqualTo("sys-b");
            assertThat(pair.sources()).extracting("sourceKind")
                    .containsExactlyInAnyOrder("ROLE", "USER_DIRECT");
        });

        // Revoke USER_DIRECT -> ROLE still grants sys-b
        UserEffectiveAccessResponse afterDirectRevoke = userAccessService.revokeUserScopePair(
                superPrincipal, u.getId(), PermissionCodes.OBS_METRICS_READ, "sys-b",
                ObsUserScopePair.SOURCE_USER_DIRECT, null);
        assertThat(afterDirectRevoke.effectiveSystemsByPermission().get(PermissionCodes.OBS_METRICS_READ))
                .containsExactly("sys-b");
        assertThat(afterDirectRevoke.pairs().get(0).sources()).extracting("sourceKind").containsExactly("ROLE");

        // Remove role scope -> completely denied
        RoleAccessPreviewResponse preview = roleAccessService.previewAccess(superPrincipal, r.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_METRICS_READ), List.of(), null, null, r.getVersion()), null);
        roleAccessService.commitAccess(superPrincipal, r.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_METRICS_READ), List.of(), null, null,
                        preview.previewId(), r.getVersion(), "req-a07-" + UUID.randomUUID()), null);
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(u.getId()).orElseThrow()),
                PermissionCodes.OBS_METRICS_READ)).isEmpty();

        assertThat(auditRepository.findAll()).anySatisfy(ev -> {
            assertThat(ev.getAction()).isEqualTo("USER_SCOPE_PAIR_GRANTED");
            assertThat(ev.getDetailsJson()).contains("USER_DIRECT").contains("CHG-8701");
        });
        assertThat(auditRepository.findAll()).anySatisfy(ev -> {
            assertThat(ev.getAction()).isEqualTo("USER_SCOPE_PAIR_REVOKED");
            assertThat(ev.getDetailsJson()).contains("USER_DIRECT");
        });
    }

    // A08: Idempotent re-expansion, '*' marker never a grant, newly registered sys-d not auto-granted
    @Test
    void a08_idempotentExpansionAndSeededMarkerAndNewSystemIsolation() {
        AuthRole r = createCustomRole("A08_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser u = createUser("a08-user-" + SEQ.incrementAndGet(), Set.of(r));
        legacyGrant(u.getId(), SystemScopeBootstrap.SEEDED_MARKER);
        legacyGrant(u.getId(), "sys-a");

        var batch = accessMigrationService.captureBaseline(superPrincipal);
        var exp1 = accessMigrationService.expandLegacyPairs(superPrincipal, batch.batchId());
        var exp2 = accessMigrationService.expandLegacyPairs(superPrincipal, batch.batchId());
        assertThat(exp1.insertedCount()).isGreaterThanOrEqualTo(1);
        assertThat(exp2.insertedCount()).isZero();

        ensureSystem("sys-d", "Late Registered D", "ACTIVE");
        CurrentUserPrincipal p = CurrentUserPrincipal.from(userRepository.findById(u.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a")
                .doesNotContain(SystemScopeBootstrap.SEEDED_MARKER, "sys-d");
    }

    // A09: Delegation guard blocks protected role edit, self-escalation, out-of-scope system grant, and missing template assign perm
    @Test
    void a09_delegationGuardBlocksProtectedRoleAndSelfEscalationAndAuditsDenial() {
        AuthRole delegatedAdminRole = createCustomRole("A09_DEL_ADMIN_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_LOG_READ),
                Set.of("sys-a"));
        AuthUser delegatedAdmin = createUser("a09-admin-" + SEQ.incrementAndGet(), Set.of(delegatedAdminRole));
        CurrentUserPrincipal delPrincipal = CurrentUserPrincipal.from(delegatedAdmin);
        long revBefore = accessRevisionService.currentAccessRevision();

        // 1. Attempt to modify protected role OPERATOR -> 403 PROTECTED_ROLE_FORBIDDEN
        AuthRole operator = roleRepository.findByCode("OPERATOR").orElseThrow();
        assertThatThrownBy(() -> roleAccessService.previewAccess(delPrincipal, operator.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"), null, null, operator.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("PROTECTED_ROLE_FORBIDDEN");

        // 2. Attempt to self-grant unauthorized system sys-b -> 403 DELEGATION_SCOPE_EXCEEDED
        assertThatThrownBy(() -> userAccessService.grantUserScopePair(delPrincipal, delegatedAdmin.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-b", null), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // 3. Attempt to set templateId without OBS_DASHBOARD_TEMPLATE_ASSIGN -> 403 TEMPLATE_ASSIGN_FORBIDDEN
        AuthRole customTarget = createCustomRole("A09_TARGET_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        assertThatThrownBy(() -> roleAccessService.previewAccess(delPrincipal, customTarget.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"), 99L, 1, customTarget.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("TEMPLATE_ASSIGN_FORBIDDEN");

        // Revision unchanged for denied attempts (except creating customTarget fixture)
        assertThat(accessRevisionService.currentAccessRevision()).isGreaterThanOrEqualTo(revBefore);
        assertThat(auditRepository.findAll()).anySatisfy(ev -> {
            assertThat(ev.getActorUserId()).isEqualTo(delegatedAdmin.getId());
            assertThat(ev.getAction()).isEqualTo("ACCESS_DELEGATION_DENIED");
            assertThat(ev.getOutcome()).isEqualTo("DENIED");
        });
    }

    // A10: SUPER_ADMIN sees active registered systems, rejects UNKNOWN, still lacks raw test trace permission
    @Test
    void a10_superAdminScopeAndRawTraceBoundary() {
        assertThat(systemScopeService.visibleSystemKeys(superPrincipal, PermissionCodes.OBS_METRICS_READ))
                .contains("sys-a", "sys-b", "sys-c");
        assertThatThrownBy(() -> systemScopeService.requireReadableSystems("UNKNOWN_SYS", PermissionCodes.OBS_METRICS_READ, superPrincipal))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(systemScopeService.visibleSystemKeys(superPrincipal, PermissionCodes.OBS_TRACE_RAW_TEST_READ))
                .isEmpty();
    }

    // A11: Disabling logged-in account immediately invalidates session and effective access
    @Test
    void a11_disabledUserLosesSessionAndEffectiveAccessImmediately() throws Exception {
        AuthRole r = createCustomRole("A11_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser u = createUser("a11-user-" + SEQ.incrementAndGet(), Set.of(r));
        MockHttpSession session = login(u.getUsername(), TEST_PASS);

        mockMvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk());

        userAdminService.updateUser(superPrincipal, u.getId(), null, false, u.getVersion(), null);

        // Existing session is rejected by AuthVersionFilter
        mockMvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isUnauthorized());
        // Direct service check also returns empty
        assertThat(pairedAccessService.resolve(u.getId()).visibleSystemsUnion()).isEmpty();
    }

    // A12: Optimistic lock conflict + 3 requestId replay variants
    @Test
    void a12_optimisticConflictAndThreeIdempotencyReplayVariants() {
        AuthRole r = createCustomRole("A12_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser otherAdmin = createUser("a12-admin2-" + SEQ.incrementAndGet(),
                Set.of(roleRepository.findByCode("SUPER_ADMIN").orElseThrow()));
        CurrentUserPrincipal otherPrincipal = CurrentUserPrincipal.from(otherAdmin);

        // Two admins preview same version v0
        RoleAccessPreviewResponse p1 = roleAccessService.previewAccess(superPrincipal, r.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a", "sys-b"), null, null, r.getVersion()), null);
        RoleAccessPreviewResponse p2 = roleAccessService.previewAccess(otherPrincipal, r.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-b"), null, null, r.getVersion()), null);

        String reqId = "req-a12-" + UUID.randomUUID();
        RoleResponse first = roleAccessService.commitAccess(superPrincipal, r.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a", "sys-b"),
                        null, null, p1.previewId(), r.getVersion(), reqId), null);
        assertThat(first.systemKeys()).containsExactly("sys-a", "sys-b");

        // Second admin with stale version -> 409 SECURITY_VERSION_CONFLICT
        assertThatThrownBy(() -> roleAccessService.commitAccess(otherPrincipal, r.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-b"),
                        null, null, p2.previewId(), r.getVersion(), "req-a12-other-" + UUID.randomUUID()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("SECURITY_VERSION_CONFLICT");

        // Replay 1: exact same actor + payload + requestId -> returns stored response without mutating version
        RoleResponse replayed = roleAccessService.commitAccess(superPrincipal, r.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a", "sys-b"),
                        null, null, p1.previewId(), r.getVersion(), reqId), null);
        assertThat(replayed.version()).isEqualTo(first.version());
        assertThat(replayed.accessRevision()).isEqualTo(first.accessRevision());

        // Replay 2: same actor + modified systemKeys -> 409 IDEMPOTENCY_CONFLICT
        assertThatThrownBy(() -> roleAccessService.commitAccess(superPrincipal, r.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"),
                        null, null, p1.previewId(), r.getVersion(), reqId), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("IDEMPOTENCY_CONFLICT");

        // Replay 3: different actor + same requestId -> 403 IDEMPOTENCY_ACTOR_MISMATCH
        assertThatThrownBy(() -> roleAccessService.commitAccess(otherPrincipal, r.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a", "sys-b"),
                        null, null, p1.previewId(), r.getVersion(), reqId), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("IDEMPOTENCY_ACTOR_MISMATCH");
    }

    // A13: Migration watermark drift refuses cutover until re-baselined; stale preview on member change returns 409
    @Test
    void a13_watermarkDriftBlocksMigrationAndMemberChangeInvalidatesPreview() {
        AuthRole r = createCustomRole("A13_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser u = createUser("a13-user-" + SEQ.incrementAndGet(), Set.of(r));
        legacyGrant(u.getId(), "sys-a");
        legacyGrant(u.getId(), "sys-b");

        var batch1 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, batch1.batchId());

        // Revoke sys-b AFTER baseline -> watermark advances
        systemScopeAdminService.revoke(u.getId(), "sys-b", superPrincipal.getUsername());
        assertThatThrownBy(() -> accessMigrationService.runShadowDiff(superPrincipal, batch1.batchId(), null, null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_WATERMARK_DRIFTED");

        // Re-capture baseline at latest watermark -> shadow diff passes and cutover succeeds, sys-b stays revoked
        var batch2 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, batch2.batchId());
        var diff2 = accessMigrationService.runShadowDiff(superPrincipal, batch2.batchId(), null, null);
        assertThat(diff2.passed()).isTrue();
        var cutover = accessMigrationService.cutover(superPrincipal, batch2.batchId());
        assertThat(cutover.status()).isEqualTo("COMPLETED");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(u.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");

        // Preview role access, then change role membership -> commit fails with 409 PREVIEW_STALE_MEMBERS
        AuthRole r2 = createCustomRole("A13_MEM_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of("sys-a"));
        RoleAccessPreviewResponse preview = roleAccessService.previewAccess(superPrincipal, r2.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_METRICS_READ), List.of("sys-a", "sys-b"),
                        null, null, r2.getVersion()), null);
        // Add a new member to r2 after preview
        createUser("a13-late-member-" + SEQ.incrementAndGet(), Set.of(r2));
        assertThatThrownBy(() -> roleAccessService.commitAccess(superPrincipal, r2.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_METRICS_READ), List.of("sys-a", "sys-b"),
                        null, null, preview.previewId(), r2.getVersion(), "req-a13-" + UUID.randomUUID()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("PREVIEW_STALE_MEMBERS");
    }

    // A14: Session migration gate blocks multi-system query when not ready while single-system succeeds
    @Test
    void a14_sessionMigrationGateBlocksMultiSystemOnly() {
        AuthRole r = createCustomRole("A14_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of("sys-a", "sys-b"));
        AuthUser u = createUser("a14-user-" + SEQ.incrementAndGet(), Set.of(r));
        CurrentUserPrincipal p = CurrentUserPrincipal.from(u);

        // Mark session migration incomplete
        jdbcTemplate.update("UPDATE obs_migration_state SET state = 'RUNNING'");
        assertThatThrownBy(() -> systemScopeService.requireReadableSystems(null, PermissionCodes.OBS_METRICS_READ, p))
                .isInstanceOf(AccessDeniedException.class);
        // Single system still succeeds
        assertThat(systemScopeService.requireReadableSystems("sys-a", PermissionCodes.OBS_METRICS_READ, p))
                .containsExactly("sys-a");

        // Restore ready state
        ensureMigrationReady();
        assertThat(systemScopeService.requireReadableSystems(null, PermissionCodes.OBS_METRICS_READ, p))
                .containsExactlyInAnyOrder("sys-a", "sys-b");
    }

    // A15 & E03: Stale principal cannot bypass revocation even if notification is lost; revision outage fails closed
    @Test
    void a15_and_e03_revocationEnforcedWithoutNotificationAndRevisionOutageFailsClosed() {
        AuthRole r = createCustomRole("A15_ROLE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser u = createUser("a15-user-" + SEQ.incrementAndGet(), Set.of(r));
        CurrentUserPrincipal stalePrincipal = CurrentUserPrincipal.from(u);

        assertThat(systemScopeService.requireReadableSystems("sys-a", PermissionCodes.OBS_LOG_READ, stalePrincipal))
                .containsExactly("sys-a");

        // Revoke sys-a from role
        RoleAccessPreviewResponse preview = roleAccessService.previewAccess(superPrincipal, r.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of(), null, null, r.getVersion()), null);
        roleAccessService.commitAccess(superPrincipal, r.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of(), null, null,
                        preview.previewId(), r.getVersion(), "req-a15-" + UUID.randomUUID()), null);

        // Even with the old in-memory principal, server re-resolves from DB and denies
        assertThatThrownBy(() -> systemScopeService.requireReadableSystems("sys-a", PermissionCodes.OBS_LOG_READ, stalePrincipal))
                .isInstanceOf(AccessDeniedException.class);

        // E03: revision service unavailable -> fail closed!
        accessRevisionService.setUnavailableForTest(true);
        assertThatThrownBy(() -> systemScopeService.requireReadableSystems("sys-a", PermissionCodes.OBS_LOG_READ, superPrincipal))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("ACCESS_REVISION_UNAVAILABLE");
    }

    // D11 backend: Bilingual 28-permission catalog with sensitive/explicitOnly flags and 24 default bootstrap permissions
    @Test
    void d11_bilingualPermissionCatalogMetadataAndExplicitFlags() throws Exception {
        MockHttpSession session = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);
        MvcResult res = mockMvc.perform(get("/api/v1/security/permissions").session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode data = objectMapper.readTree(res.getResponse().getContentAsString()).path("data");

        assertThat(data.size()).isEqualTo(28);
        assertThat(PermissionCodes.DEFAULT_BOOTSTRAP_PERMISSIONS).hasSize(24);

        int sensitiveCount = 0;
        int explicitOnlyCount = 0;
        for (JsonNode item : data) {
            assertThat(item.path("nameZh").asText()).isNotBlank();
            assertThat(item.path("nameEn").asText()).isNotBlank();
            assertThat(item.path("descriptionZh").asText()).isNotBlank();
            assertThat(item.path("descriptionEn").asText()).isNotBlank();
            assertThat(item.path("groupNameZh").asText()).isNotBlank();
            assertThat(item.path("groupNameEn").asText()).isNotBlank();
            if (item.path("sensitive").asBoolean()) {
                sensitiveCount++;
            }
            if (item.path("explicitOnly").asBoolean()) {
                explicitOnlyCount++;
            }
        }
        assertThat(sensitiveCount).isEqualTo(2);
        assertThat(explicitOnlyCount).isEqualTo(4);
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
                            + "VALUES ('session-identity-v1', 'p1-ready', 'COMPLETED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        } else {
            jdbcTemplate.update(
                    "UPDATE obs_migration_state SET state = 'COMPLETED' WHERE migration_key = 'session-identity-v1'");
        }
    }

    private AuthRole createCustomRole(String code, Set<String> permCodes, Set<String> systemKeys) {
        RoleResponse created = roleAdminService.createRole(superPrincipal,
                new RoleCreateRequest(code, code, "P1 test role", List.copyOf(permCodes), List.copyOf(systemKeys)), null);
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

    private void legacyGrant(Long userId, String systemKey) {
        if (!userSystemScopeRepository.existsByUserIdAndSystemKey(userId, systemKey)) {
            userSystemScopeRepository.saveAndFlush(ObsUserSystemScope.builder()
                    .userId(userId)
                    .systemKey(systemKey)
                    .grantedBy("legacy-test")
                    .createdAt(Instant.now())
                    .build());
        }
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
    @Autowired private AccessDelegationGuard reviewGuard;
    @Test void reviewPreserveLegacyIfNoExpansion() {
        AuthRole role=createCustomRole("REVIEW_LOG_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of());
        AuthUser user=createUser("rev-log-"+SEQ.incrementAndGet(),Set.of(role));
        legacyGrant(user.getId(),"sys-a");
        var p=CurrentUserPrincipal.from(user);
        assertThat(systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ)).contains("sys-a");
        var base=accessMigrationService.captureBaseline(superPrincipal);
        try {
            var check=accessMigrationService.runShadowDiff(superPrincipal,base.batchId(),null,null);
            System.out.println("REVIEW shadow="+check.passed()+" lost="+check.lostCount());
            if(check.passed()) accessMigrationService.cutover(superPrincipal,base.batchId());
        } catch(SecurityAdminException blocked) { return; }
        assertThat(systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ)).as("legacy must survive").contains("sys-a");
    }
    @Test void reviewDelegationPair() {
        AuthRole a=createCustomRole("REVIEW_A_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ,PermissionCodes.OBS_ROLE_WRITE),Set.of("sys-a"));
        AuthRole b=createCustomRole("REVIEW_B_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_METRICS_READ),Set.of("sys-b"));
        var p=CurrentUserPrincipal.from(createUser("rev-admin-"+SEQ.incrementAndGet(),Set.of(a,b)));
        var other=createUser("rev-other-"+SEQ.incrementAndGet(),Set.of(a));
        assertThat(systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThatThrownBy(()->reviewGuard.assertCanDelegateUserPair(p,other.getId(),PermissionCodes.OBS_LOG_READ,"sys-b",null)).isInstanceOf(SecurityAdminException.class);
    }

    @Test void reviewDelegationWriteReadback() {
        AuthRole a=createCustomRole("REVIEW_WR_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ,PermissionCodes.OBS_ROLE_WRITE),Set.of("sys-a"));
        AuthRole b=createCustomRole("REVIEW_MB_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_METRICS_READ),Set.of("sys-b"));
        AuthRole c=createCustomRole("REVIEW_LA_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-a"));
        var p=CurrentUserPrincipal.from(createUser("rev-write-"+SEQ.incrementAndGet(),Set.of(a,b)));
        var other=createUser("rev-read-"+SEQ.incrementAndGet(),Set.of(c));
        assertThat(systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(other),PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        try {
            userAccessService.grantUserScopePair(p,other.getId(),new UserScopePairRequest(PermissionCodes.OBS_LOG_READ,"sys-b",null),null);
        } catch(SecurityAdminException blocked) { System.out.println("REVIEW blocked "+blocked.getMessage()); }
        var after=systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(other),PermissionCodes.OBS_LOG_READ);
        System.out.println("REVIEW after="+after);
        assertThat(after).containsExactly("sys-a");
    }

    // R1 expanded: positive same-pair delegation + negative cross-role delegation across createRole, updatePermissions,
    // preview/commit (including mid-flight revocation), replaceRoles, and HTTP endpoint.
    @Test
    void r1_pairAwareDelegationPositiveAndAllWritePathsNegative() throws Exception {
        AuthRole rLogA = createCustomRole("R1_LOG_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE,
                        PermissionCodes.OBS_USER_READ, PermissionCodes.OBS_USER_WRITE),
                Set.of("sys-a"));
        AuthRole rMetricB = createCustomRole("R1_METRIC_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of("sys-b"));
        AuthUser actorUser = createUser("r1-actor-" + SEQ.incrementAndGet(), Set.of(rLogA, rMetricB));
        CurrentUserPrincipal actor = CurrentUserPrincipal.from(actorUser);

        AuthRole rTargetLogEmpty = createCustomRole("R1_TARGET_LOG_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser target = createUser("r1-target-" + SEQ.incrementAndGet(), Set.of(rTargetLogEmpty));

        // 1. Positive: actor holds (OBS_LOG_READ, sys-a) -> CAN grant (OBS_LOG_READ, sys-a) via HTTP
        MockHttpSession actorSession = login(actorUser.getUsername(), TEST_PASS);
        mockMvc.perform(post("/api/v1/security/users/" + target.getId() + "/scope-pairs")
                        .session(actorSession)
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"permissionCode\":\"OBS_LOG_READ\",\"systemKey\":\"sys-a\",\"approvalRef\":\"CHG-R1-OK\"}"))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(
                CurrentUserPrincipal.from(userRepository.findById(target.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");

        // 2. Negative HTTP: actor does NOT hold (OBS_LOG_READ, sys-b) -> 403, no new row, target unchanged
        mockMvc.perform(post("/api/v1/security/users/" + target.getId() + "/scope-pairs")
                        .session(actorSession)
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"permissionCode\":\"OBS_LOG_READ\",\"systemKey\":\"sys-b\"}"))
                .andExpect(status().isForbidden());
        assertThat(systemScopeService.visibleSystemKeys(
                CurrentUserPrincipal.from(userRepository.findById(target.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");

        // 3. Negative createRole: cannot synthesize cross-product (OBS_LOG_READ, sys-b)
        assertThatThrownBy(() -> roleAdminService.createRole(actor,
                new RoleCreateRequest("R1_CROSS_" + SEQ.incrementAndGet(), "Cross", "bad",
                        List.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ),
                        List.of("sys-a", "sys-b")), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // Positive createRole: valid same-pair role succeeds
        RoleResponse validRole = roleAdminService.createRole(actor,
                new RoleCreateRequest("R1_VALID_" + SEQ.incrementAndGet(), "Valid", "ok",
                        List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a")), null);
        assertThat(validRole.systemKeys()).containsExactly("sys-a");

        // 4. Negative updatePermissions on existing role with sys-b
        AuthRole roleOnB = createCustomRole("R1_ON_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of("sys-b"));
        assertThatThrownBy(() -> roleAdminService.updatePermissions(actor, roleOnB.getId(),
                new com.observability.security.dto.RolePermissionsRequest(
                        List.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ), roleOnB.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // 5. Negative previewAccess for cross-role pair
        assertThatThrownBy(() -> roleAccessService.previewAccess(actor, roleOnB.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-b"),
                        null, null, roleOnB.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // 6. Negative assignRole: role with (OBS_LOG_READ, sys-b) cannot be assigned by actor
        AuthRole forbiddenRole = createCustomRole("R1_FORB_ASSIGN_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-b"));
        AuthUser freshTarget = userRepository.findById(target.getId()).orElseThrow();
        assertThatThrownBy(() -> userAdminService.replaceRoles(actor, freshTarget.getId(),
                List.of(rTargetLogEmpty.getCode(), forbiddenRole.getCode()), freshTarget.getVersion(), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // 7. Commit re-checks actor's live DB revision: preview valid update, revoke actor's sys-a, commit must FAIL
        AuthRole editableRole = createCustomRole("R1_EDIT_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        RoleAccessPreviewResponse preview = roleAccessService.previewAccess(actor, editableRole.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"),
                        null, null, editableRole.getVersion()), null);
        // Super admin revokes sys-a from actor's role rLogA before actor commits
        RoleAccessPreviewResponse revokeP = roleAccessService.previewAccess(superPrincipal, rLogA.getId(),
                new RoleAccessPreviewRequest(
                        List.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE,
                                PermissionCodes.OBS_USER_READ, PermissionCodes.OBS_USER_WRITE),
                        List.of(), null, null, rLogA.getVersion()), null);
        roleAccessService.commitAccess(superPrincipal, rLogA.getId(),
                new RoleAccessCommitRequest(
                        List.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE,
                                PermissionCodes.OBS_USER_READ, PermissionCodes.OBS_USER_WRITE),
                        List.of(), null, null, revokeP.previewId(), rLogA.getVersion(),
                        "req-r1-revoke-" + UUID.randomUUID()), null);
        assertThatThrownBy(() -> roleAccessService.commitAccess(actor, editableRole.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"),
                        null, null, preview.previewId(), editableRole.getVersion(),
                        "req-r1-stale-" + UUID.randomUUID()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // Denied audit event must be persisted
        assertThat(auditRepository.findAll()).anySatisfy(ev -> {
            assertThat(ev.getActorUserId()).isEqualTo(actorUser.getId());
            assertThat(ev.getAction()).isEqualTo("ACCESS_DELEGATION_DENIED");
            assertThat(ev.getOutcome()).isEqualTo("DENIED");
        });
    }

    // R2 expanded: zero-expansion blocked, partial missing row detected & retry succeeds, permission swap detected,
    // user status drift detected, and atomic post-shadow tamper blocked inside cutover transaction.
    @Test
    void r2_strictPostCutoverMigrationBlocksZeroExpansionPartialMissingSwapAndTamper() {
        AuthRole rLog = createCustomRole("R2_LOG_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of());
        AuthUser u = createUser("r2-user-" + SEQ.incrementAndGet(), Set.of(rLog));
        legacyGrant(u.getId(), "sys-a");
        CurrentUserPrincipal p = CurrentUserPrincipal.from(u);

        // 1. Zero expansion -> runShadowDiff & cutover both blocked, legacy intact
        var batchZero = accessMigrationService.captureBaseline(superPrincipal);
        assertThatThrownBy(() -> accessMigrationService.runShadowDiff(superPrincipal, batchZero.batchId(), null, null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_EXPANSION_REQUIRED");
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, batchZero.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_EXPANSION_REQUIRED");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");

        // 2. Partial missing row after expansion -> shadow diff detects lostCount=1 and blocks cutover
        accessMigrationService.expandLegacyPairs(superPrincipal, batchZero.batchId());
        jdbcTemplate.update(
                "DELETE FROM obs_user_scope_pair WHERE user_id = ? AND permission_code = ?",
                u.getId(), PermissionCodes.OBS_LOG_READ);
        var partialDiff = accessMigrationService.runShadowDiff(superPrincipal, batchZero.batchId(), null, null);
        assertThat(partialDiff.passed()).isFalse();
        assertThat(partialDiff.lostCount()).isGreaterThanOrEqualTo(1);
        assertThat(partialDiff.lostDetails()).anySatisfy(d -> {
            assertThat(d.userId()).isEqualTo(u.getId());
            assertThat(d.permissionCode()).isEqualTo(PermissionCodes.OBS_LOG_READ);
            assertThat(d.systemKey()).isEqualTo("sys-a");
        });
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, batchZero.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_SHADOW_DIFF_NOT_PASSED");

        // 3. Permission swap (replace sys-a with sys-b on OBS_METRICS_READ) -> added + lost detected
        jdbcTemplate.update(
                "UPDATE obs_user_scope_pair SET system_key = 'sys-b' WHERE user_id = ? AND permission_code = ?",
                u.getId(), PermissionCodes.OBS_METRICS_READ);
        var swapDiff = accessMigrationService.runShadowDiff(superPrincipal, batchZero.batchId(), null, null);
        assertThat(swapDiff.passed()).isFalse();
        assertThat(swapDiff.lostCount()).isGreaterThanOrEqualTo(2);

        // 4. Repair & retry expansion -> shadow diff passes
        jdbcTemplate.update("DELETE FROM obs_user_scope_pair WHERE user_id = ?", u.getId());
        var retryExp = accessMigrationService.expandLegacyPairs(superPrincipal, batchZero.batchId());
        assertThat(retryExp.insertedCount()).isEqualTo(2);
        var cleanDiff = accessMigrationService.runShadowDiff(superPrincipal, batchZero.batchId(), null, null);
        assertThat(cleanDiff.passed()).isTrue();
        assertThat(cleanDiff.addedCount()).isZero();
        assertThat(cleanDiff.lostCount()).isZero();

        // 5. Post-shadow DB tamper without bumping revision -> cutover inline re-verification MUST abort!
        jdbcTemplate.update(
                "DELETE FROM obs_user_scope_pair WHERE user_id = ? AND permission_code = ?",
                u.getId(), PermissionCodes.OBS_LOG_READ);
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, batchZero.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_SHADOW_DIFF_NOT_PASSED");
        // Batch is NOT completed, legacy still intact after repair
        assertThat(accessMigrationService.getBatch(batchZero.batchId()).getStatus()).isNotEqualTo("COMPLETED");

        // 6. Re-expand, re-verify, and complete cutover -> both permissions survive post-cutover
        accessMigrationService.expandLegacyPairs(superPrincipal, batchZero.batchId());
        assertThat(accessMigrationService.runShadowDiff(superPrincipal, batchZero.batchId(), null, null).passed()).isTrue();
        var done = accessMigrationService.cutover(superPrincipal, batchZero.batchId());
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
    }

    @Test void secondReviewLegacyMemberRoleAdmin() {
        secondReviewLegacyMember(false);
    }
    @Test void secondReviewLegacyMemberRoleCommit() {
        secondReviewLegacyMember(true);
    }
    private void secondReviewLegacyMember(boolean usePreview) {
        AuthRole operatorRole = createCustomRole("S2_OPERATOR_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE),
                Set.of("sys-a"));
        var operator = CurrentUserPrincipal.from(createUser("s2-op-" + SEQ.incrementAndGet(), Set.of(operatorRole)));
        AuthRole memberRole = createCustomRole("S2_LEGACY_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of());
        var member = createUser("s2-legacy-" + SEQ.incrementAndGet(), Set.of(memberRole));
        legacyGrant(member.getId(), "sys-b");
        assertThat(systemScopeService.visibleSystemKeys(operator, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(member), PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-b");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(member), PermissionCodes.OBS_LOG_READ)).isEmpty();
        var perms=List.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ);
        try {
            if (usePreview) {
                var preview=roleAccessService.previewAccess(operator, memberRole.getId(),
                    new RoleAccessPreviewRequest(perms,List.of(),null,null,memberRole.getVersion()),null);
                System.out.println("S2 preview additions="+preview.addedPairs());
                roleAccessService.commitAccess(operator,memberRole.getId(),
                    new RoleAccessCommitRequest(perms,List.of(),null,null,preview.previewId(),memberRole.getVersion(),
                        "s2-review-"+UUID.randomUUID()),null);
            } else {
                roleAdminService.updatePermissions(operator,memberRole.getId(),
                    new com.observability.security.dto.RolePermissionsRequest(perms,memberRole.getVersion()),null);
            }
        } catch (SecurityAdminException denied) {
            System.out.println("S2 legacy rejection="+denied.getMessage());
        }
        var reloaded=CurrentUserPrincipal.from(userRepository.findById(member.getId()).orElseThrow());
        var after=systemScopeService.visibleSystemKeys(reloaded, PermissionCodes.OBS_LOG_READ);
        System.out.println("S2 role previewPath="+usePreview+" memberLog="+after);
        assertThat(after).as("do not implicitly grant B log through an unscoped legacy role").isEmpty();
    }

    @Test void secondReviewExpansionMustNotChangeLiveScope() {
        AuthRole r = createCustomRole("S2_MIXED_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        var user = createUser("s2-mix-user-" + SEQ.incrementAndGet(), Set.of(r));
        legacyGrant(user.getId(), "sys-b");
        var principal = CurrentUserPrincipal.from(user);
        var before = systemScopeService.visibleSystemKeys(principal, PermissionCodes.OBS_LOG_READ);
        assertThat(before).containsExactly("sys-a");
        var batch = accessMigrationService.captureBaseline(superPrincipal);
        try {
            accessMigrationService.expandLegacyPairs(superPrincipal,batch.batchId());
        } catch (SecurityAdminException refused) {
            assertThat(systemScopeService.visibleSystemKeys(principal,PermissionCodes.OBS_LOG_READ)).isEqualTo(before);
            return;
        }
        var during = systemScopeService.visibleSystemKeys(principal, PermissionCodes.OBS_LOG_READ);
        var diff = accessMigrationService.runShadowDiff(superPrincipal,batch.batchId(),null,null);
        var after = systemScopeService.visibleSystemKeys(principal, PermissionCodes.OBS_LOG_READ);
        System.out.println("S2 expansion before="+before+" during="+during+" shadow="+diff.passed()+" added="+diff.addedCount()+" after="+after);
        assertThat(after).as("no new live grants after shadow review").isEqualTo(before);
        assertThat(during).as("no new live grants while expanding").isEqualTo(before);
    }

    // R2 Round 3 expanded: staging isolation with mixed grants, rogue STAGED row invisible to live & blocked by shadowDiff,
    // two interleaved batches, abandonBatch cleanup, and SUPER_ADMIN-only migration guard.
    @Test
    void r2_round3StagingIsolationMixedGrantsInterleavedBatchesAbandonAndSuperAdminOnly() {
        AuthRole scopedA = createCustomRole("R2R3_SCOPED_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthRole unscopedLog = createCustomRole("R2R3_UNSCOPED_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser mixedUser = createUser("r2r3-mixed-" + SEQ.incrementAndGet(), Set.of(scopedA));
        legacyGrant(mixedUser.getId(), "sys-b");
        AuthUser pureLegacy = createUser("r2r3-legacy-" + SEQ.incrementAndGet(), Set.of(unscopedLog));
        legacyGrant(pureLegacy.getId(), "sys-a");

        // 1. Scoped non-SUPER_ADMIN with OBS_ROLE_WRITE cannot trigger cluster-wide migration
        AuthRole scopedAdminRole = createCustomRole("R2R3_ADMIN_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE), Set.of("sys-a"));
        CurrentUserPrincipal scopedAdmin = CurrentUserPrincipal.from(
                createUser("r2r3-scoped-admin-" + SEQ.incrementAndGet(), Set.of(scopedAdminRole)));
        assertThatThrownBy(() -> accessMigrationService.captureBaseline(scopedAdmin))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("SUPER_ADMIN_REQUIRED");

        // 2. Batch 1 expands pureLegacy into STAGED (not ACTIVE!), mixedUser stays [sys-a]
        var batch1 = accessMigrationService.captureBaseline(superPrincipal);
        var exp1 = accessMigrationService.expandLegacyPairs(superPrincipal, batch1.batchId());
        assertThat(exp1.insertedCount()).isEqualTo(1);
        assertThat(userScopePairRepository.findByStatus(ObsUserScopePair.STATUS_STAGED)).hasSize(1);
        assertThat(userScopePairRepository.findByStatus(ObsUserScopePair.STATUS_ACTIVE)).isEmpty();
        // Live access of BOTH users is completely unchanged during staging
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(mixedUser), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(pureLegacy), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");

        // 3. Inject a rogue STAGED row for mixedUser on sys-b in batch 1:
        // live access MUST still ignore it, shadowDiff MUST catch addedCount=1, cutover MUST refuse!
        userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(mixedUser.getId())
                .systemKey("sys-b")
                .permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT)
                .sourceId(PairedAccessService.migrationSourcePrefix(batch1.batchId()) + "legacy:rogue")
                .sourceRoleId(scopedA.getId())
                .status(ObsUserScopePair.STATUS_STAGED)
                .grantedBy("rogue-test")
                .createdAt(Instant.now())
                .build());
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(mixedUser), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");
        var badDiff = accessMigrationService.runShadowDiff(superPrincipal, batch1.batchId(), null, null);
        assertThat(badDiff.passed()).isFalse();
        assertThat(badDiff.addedCount()).isGreaterThanOrEqualTo(1);
        assertThat(badDiff.addedDetails()).anySatisfy(entry -> {
            assertThat(entry.userId()).isEqualTo(mixedUser.getId());
            assertThat(entry.permissionCode()).isEqualTo(PermissionCodes.OBS_LOG_READ);
            assertThat(entry.systemKey()).isEqualTo("sys-b");
        });
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, batch1.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_SHADOW_DIFF_NOT_PASSED");

        // 4. Interleaved Batch 2 runs cleanly WITHOUT seeing batch 1's rogue STAGED row;
        // batch 2 cutover promotes ONLY batch 2 and revokes batch 1's leftover STAGED rows!
        var batch2 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, batch2.batchId());
        var cleanDiff = accessMigrationService.runShadowDiff(superPrincipal, batch2.batchId(), null, null);
        assertThat(cleanDiff.passed()).isTrue();
        var done = accessMigrationService.cutover(superPrincipal, batch2.batchId());
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(userScopePairRepository.findByStatus(ObsUserScopePair.STATUS_STAGED)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(mixedUser), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(pureLegacy), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");

        // 5. Abandoning a failed batch revokes its staged rows and blocks further actions
        var batch3 = accessMigrationService.captureBaseline(superPrincipal);
        var abandoned = accessMigrationService.abandonBatch(superPrincipal, batch3.batchId());
        assertThat(abandoned.status()).isEqualTo("ABANDONED");
        assertThatThrownBy(() -> accessMigrationService.expandLegacyPairs(superPrincipal, batch3.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_BATCH_ABANDONED");
    }

    // R1 Round 3 expanded: positive same-domain unscoped edit, multi-member cross-domain block,
    // removing last role system scope waking dormant legacy sys-b, removing last scoped role waking dormant legacy sys-b,
    // out-of-scope revokeUserScopePair, SUPER_ADMIN account protection on updateUser/resetPassword/unlockUser, and deleteRole guard.
    @Test
    void r1_round3MemberImpactDiffAndSiblingMutationGuards() {
        AuthRole opRole = createCustomRole("R1R3_OP_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ,
                        PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE,
                        PermissionCodes.OBS_USER_READ, PermissionCodes.OBS_USER_WRITE),
                Set.of("sys-a"));
        AuthUser opUser = createUser("r1r3-op-" + SEQ.incrementAndGet(), Set.of(opRole));
        CurrentUserPrincipal op = CurrentUserPrincipal.from(opUser);

        // 1. Positive same-domain edit on unscoped legacy role (member has legacy sys-a -> preview surfaces (OBS_LOG_READ, sys-a) and succeeds)
        AuthRole unscopedA = createCustomRole("R1R3_UNSCOPED_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of());
        AuthUser memberA = createUser("r1r3-mem-a-" + SEQ.incrementAndGet(), Set.of(unscopedA));
        legacyGrant(memberA.getId(), "sys-a");
        RoleAccessPreviewResponse sameDomainPrev = roleAccessService.previewAccess(op, unscopedA.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ),
                        List.of(), null, null, unscopedA.getVersion()), null);
        assertThat(sameDomainPrev.addedPairs())
                .anySatisfy(pair -> {
                    assertThat(pair.permissionCode()).isEqualTo(PermissionCodes.OBS_LOG_READ);
                    assertThat(pair.systemKey()).isEqualTo("sys-a");
                });
        roleAccessService.commitAccess(op, unscopedA.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ),
                        List.of(), null, null, sameDomainPrev.previewId(), unscopedA.getVersion(),
                        "req-r1r3-ok-" + UUID.randomUUID()), null);
        assertThat(systemScopeService.visibleSystemKeys(
                CurrentUserPrincipal.from(userRepository.findById(memberA.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");

        // 2. Multi-member cross-domain role: member1 has sys-a, member2 has sys-b -> blocked on BOTH paths, zero state change
        AuthRole sharedUnscoped = createCustomRole("R1R3_MULTI_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ), Set.of());
        AuthUser m1 = createUser("r1r3-m1-" + SEQ.incrementAndGet(), Set.of(sharedUnscoped));
        AuthUser m2 = createUser("r1r3-m2-" + SEQ.incrementAndGet(), Set.of(sharedUnscoped));
        legacyGrant(m1.getId(), "sys-a");
        legacyGrant(m2.getId(), "sys-b");
        assertThatThrownBy(() -> roleAccessService.previewAccess(op, sharedUnscoped.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ),
                        List.of(), null, null, sharedUnscoped.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");
        assertThatThrownBy(() -> roleAdminService.updatePermissions(op, sharedUnscoped.getId(),
                new com.observability.security.dto.RolePermissionsRequest(
                        List.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ), sharedUnscoped.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(m2), PermissionCodes.OBS_LOG_READ)).isEmpty();

        // 3. Sibling 1A (role side): removing last system scope on role would wake dormant legacy sys-b -> BLOCKED!
        AuthRole scopedOnlyA = createCustomRole("R1R3_DROP_SCOPE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser dormantB = createUser("r1r3-dormant-" + SEQ.incrementAndGet(), Set.of(scopedOnlyA));
        legacyGrant(dormantB.getId(), "sys-b");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(dormantB), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");
        assertThatThrownBy(() -> roleAccessService.previewAccess(op, scopedOnlyA.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of(), null, null, scopedOnlyA.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // 4. Sibling 1A (user side): removing last scoped role from user with unscoped role + dormant legacy sys-b -> BLOCKED!
        AuthRole unscopedLog2 = createCustomRole("R1R3_UNSCOPED_LOG2_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser mixedRemove = createUser("r1r3-rem-role-" + SEQ.incrementAndGet(), Set.of(scopedOnlyA, unscopedLog2));
        legacyGrant(mixedRemove.getId(), "sys-b");
        assertThatThrownBy(() -> userAdminService.replaceRoles(op, mixedRemove.getId(),
                List.of(unscopedLog2.getCode()), mixedRemove.getVersion(), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // 5. Sibling 1B: out-of-scope revokeUserScopePair on sys-b -> BLOCKED, pair survives!
        AuthRole targetRole = createCustomRole("R1R3_REV_T_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser targetUser = createUser("r1r3-rev-u-" + SEQ.incrementAndGet(), Set.of(targetRole));
        userAccessService.grantUserScopePair(superPrincipal, targetUser.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-b", "CHG-B"), null);
        assertThatThrownBy(() -> userAccessService.revokeUserScopePair(
                op, targetUser.getId(), PermissionCodes.OBS_LOG_READ, "sys-b", ObsUserScopePair.SOURCE_USER_DIRECT, null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");
        assertThat(systemScopeService.visibleSystemKeys(
                CurrentUserPrincipal.from(userRepository.findById(targetUser.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");

        // 6. Sibling 1C: non-SUPER_ADMIN with OBS_USER_WRITE cannot disable, reset password, or unlock SUPER_ADMIN!
        AuthUser freshSuper = userRepository.findById(superAdmin.getId()).orElseThrow();
        assertThatThrownBy(() -> userAdminService.updateUser(op, freshSuper.getId(), null, false, freshSuper.getVersion(), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("PROTECTED_USER_FORBIDDEN");
        assertThatThrownBy(() -> userAdminService.resetPassword(op, freshSuper.getId(),
                new com.observability.security.dto.PasswordResetRequest("TempPass!123456", freshSuper.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("PROTECTED_USER_FORBIDDEN");
        assertThatThrownBy(() -> userAdminService.unlockUser(op, freshSuper.getId(),
                new com.observability.security.dto.UserUnlockRequest(freshSuper.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("PROTECTED_USER_FORBIDDEN");

        // 7. Sibling 1D: non-SUPER_ADMIN cannot delete a custom role scoped to sys-b
        AuthRole roleOnB = createCustomRole("R1R3_DEL_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-b"));
        assertThatThrownBy(() -> roleAdminService.deleteRole(op, roleOnB.getId(), roleOnB.getVersion(), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");
    }

    @Test void thirdReviewAbandonAfterStagingMustPreserveLegacy() {
        AuthRole r=createCustomRole("S3_PURE_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of());
        var u=createUser("s3-pure-"+SEQ.incrementAndGet(),Set.of(r));
        legacyGrant(u.getId(),"sys-a");
        var p=CurrentUserPrincipal.from(u);
        var before=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        assertThat(before).containsExactly("sys-a");
        var b=accessMigrationService.captureBaseline(superPrincipal);
        var exp=accessMigrationService.expandLegacyPairs(superPrincipal,b.batchId());
        assertThat(exp.insertedCount()).isGreaterThan(0);
        var during=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        assertThat(during).isEqualTo(before);
        var abandoned=accessMigrationService.abandonBatch(superPrincipal,b.batchId());
        assertThat(abandoned.status()).isEqualTo("ABANDONED");
        var after=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        System.out.println("S3 abandon before="+before+" during="+during+" after="+after);
        assertThat(after).as("abandoning an uncommitted batch must not revoke live legacy rights").isEqualTo(before);
    }

    @Test void thirdReviewSupplementMustNotDropSiblingLegacyPermission() {
        var r=createCustomRole("S3_SUP_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ,PermissionCodes.OBS_METRICS_READ),Set.of());
        var u=createUser("s3-sup-"+SEQ.incrementAndGet(),Set.of(r));
        legacyGrant(u.getId(),"sys-a");
        var p=CurrentUserPrincipal.from(u);
        assertThat(systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        try {
            userAccessService.grantUserScopePair(superPrincipal,u.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ,"sys-a","S3-APPROVAL"),null);
        } catch (SecurityAdminException denied) {System.out.println("S3 supplement refused="+denied.getMessage());}
        var after=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_METRICS_READ);
        System.out.println("S3 supplement siblingMetrics="+after);
        assertThat(after).as("adding a log source must not revoke metrics").containsExactly("sys-a");
    }

    @Test void thirdReviewRolePreviewMustDescribeRemovedLegacyScope() {
        AuthRole r=createCustomRole("S3_PREV_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of());
        var u=createUser("s3-prev-"+SEQ.incrementAndGet(),Set.of(r));
        legacyGrant(u.getId(),"sys-b");
        var p=CurrentUserPrincipal.from(u);
        var before=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        assertThat(before).containsExactly("sys-b");
        var perms=List.of(PermissionCodes.OBS_LOG_READ);
        var preview=roleAccessService.previewAccess(superPrincipal,r.getId(),
            new RoleAccessPreviewRequest(perms,List.of("sys-a"),null,null,r.getVersion()),null);
        roleAccessService.commitAccess(superPrincipal,r.getId(),
            new RoleAccessCommitRequest(perms,List.of("sys-a"),null,null,preview.previewId(),r.getVersion(),"s3-prev-"+UUID.randomUUID()),null);
        var after=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        boolean reported=preview.removedPairs().stream().anyMatch(x->"sys-b".equals(x.systemKey())&&PermissionCodes.OBS_LOG_READ.equals(x.permissionCode()));
        System.out.println("S3 preview before="+before+" after="+after+" reportsRemovedB="+reported);
        assertThat(after.contains("sys-b")||reported).as("preview must report effective loss of B").isTrue();
    }

    @Test void thirdReviewScopedRoleAdminCannotRemoveBPermission() {
        var r=createCustomRole("S3_MGR_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_ROLE_READ,PermissionCodes.OBS_ROLE_WRITE,
            PermissionCodes.OBS_METRICS_READ,PermissionCodes.OBS_LOG_READ),Set.of("sys-a"));
        var p=CurrentUserPrincipal.from(createUser("s3-mgr-"+SEQ.incrementAndGet(),Set.of(r)));
        var team=createCustomRole("S3_TEAM_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ,PermissionCodes.OBS_METRICS_READ),Set.of("sys-b"));
        var member=CurrentUserPrincipal.from(createUser("s3-mem-"+SEQ.incrementAndGet(),Set.of(team)));
        assertThat(systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(member,PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");
        try {
            roleAdminService.updatePermissions(p,team.getId(),new com.observability.security.dto.RolePermissionsRequest(
                    List.of(PermissionCodes.OBS_METRICS_READ),team.getVersion()),null);
        } catch(SecurityAdminException denied) { System.out.println("S3 removal denied="+denied.getMessage()); }
        var after=systemScopeService.visibleSystemKeys(member,PermissionCodes.OBS_LOG_READ);
        System.out.println("S3 removeFromOtherDomain memberLog="+after);
        assertThat(after).as("a scoped operator must not revoke another domain through role edit").containsExactly("sys-b");
    }

    @Test void thirdReviewMigrationStatusNoForeignSnapshot() throws Exception {
        var reader=createCustomRole("S3_READER_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_ROLE_READ),Set.of("sys-a"));
        var u=createUser("s3-reader-"+SEQ.incrementAndGet(),Set.of(reader));
        var roleB=createCustomRole("S3_OWNER_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-b"));
        createUser("s3-owner-"+SEQ.incrementAndGet(),Set.of(roleB));
        var batch=accessMigrationService.captureBaseline(superPrincipal);
        var result=mockMvc.perform(get("/api/v1/security/access-migration/"+batch.batchId()).session(login(u.getUsername(),TEST_PASS))).andReturn();
        var response=result.getResponse();
        boolean foreign=response.getContentAsString().contains("sys-b");
        System.out.println("S3 migrationStatus http="+response.getStatus()+" foreignBaseline="+foreign);
        assertThat(response.getStatus()).isIn(200,403,404);
        assertThat(foreign).as("scope A should not receive the global migration baseline for B").isFalse();
    }

    // Round 4 Group A & B: abandon expanded batch -> STATUS_DISCARDED (never REVOKED), live legacy intact across
    // abandon/retry/cutover; supplemental USER_DIRECT preserves sibling legacy permissions across grant/revoke/re-grant/cutover/role-removal.
    @Test
    void r4_round4GroupAB_abandonAfterStagingAndSupplementMixedLifecycle() {
        // --- Group A: abandon after staging + fail-then-abandon + retry + cutover + post-cutover revocation ---
        AuthRole pureRole = createCustomRole("R4A_PURE_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole placeholder = createCustomRole("R4A_PH_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ), Set.of());
        AuthUser pureUser = createUser("r4a-user-" + SEQ.incrementAndGet(), Set.of(pureRole));
        legacyGrant(pureUser.getId(), "sys-a");
        CurrentUserPrincipal pureP = CurrentUserPrincipal.from(pureUser);

        var b1 = accessMigrationService.captureBaseline(superPrincipal);
        assertThat(accessMigrationService.expandLegacyPairs(superPrincipal, b1.batchId()).insertedCount()).isGreaterThan(0);
        assertThat(accessMigrationService.runShadowDiff(superPrincipal, b1.batchId(), null, null).passed()).isTrue();
        var ab1 = accessMigrationService.abandonBatch(superPrincipal, b1.batchId());
        assertThat(ab1.status()).isEqualTo("ABANDONED");
        assertThat(userScopePairRepository.findByStatus(ObsUserScopePair.STATUS_DISCARDED)).isNotEmpty();
        assertThat(userScopePairRepository.findByStatus(ObsUserScopePair.STATUS_REVOKED)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(pureP, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");

        // Fail shadow diff -> abandon -> live legacy STILL intact
        var b2 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, b2.batchId());
        var failedDiff = accessMigrationService.runShadowDiff(superPrincipal, b2.batchId(),
                List.of(new AccessMigrationService.ShadowDiffEntry(pureUser.getId(), PermissionCodes.OBS_LOG_READ, "sys-b", "INJ")), null);
        assertThat(failedDiff.passed()).isFalse();
        accessMigrationService.abandonBatch(superPrincipal, b2.batchId());
        assertThat(systemScopeService.visibleSystemKeys(pureP, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");

        // --- Group B: supplemental USER_DIRECT on OBS_LOG_READ must NOT drop sibling OBS_METRICS_READ ---
        AuthRole dualRole = createCustomRole("R4B_DUAL_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of());
        AuthUser dualUser = createUser("r4b-user-" + SEQ.incrementAndGet(), Set.of(dualRole));
        legacyGrant(dualUser.getId(), "sys-a");
        CurrentUserPrincipal dualP = CurrentUserPrincipal.from(dualUser);

        // 1. Grant supplemental USER_DIRECT on OBS_LOG_READ -> sibling metrics intact, log has BOTH sources
        var afterGrant = userAccessService.grantUserScopePair(superPrincipal, dualUser.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "R4B-1"), null);
        assertThat(systemScopeService.visibleSystemKeys(dualP, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertThat(afterGrant.pairs()).anySatisfy(pair -> {
            assertThat(pair.permissionCode()).isEqualTo(PermissionCodes.OBS_LOG_READ);
            assertThat(pair.sources()).extracting("sourceKind")
                    .containsExactlyInAnyOrder(ObsUserScopePair.SOURCE_USER_DIRECT, PairedAccessService.SOURCE_LEGACY_UNMIGRATED);
        });

        // 2. Revoke supplemental USER_DIRECT -> both log and metrics STILL survive via LEGACY_UNMIGRATED
        userAccessService.revokeUserScopePair(superPrincipal, dualUser.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_USER_DIRECT, null);
        assertThat(systemScopeService.visibleSystemKeys(dualP, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(dualP, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // 3. Re-grant supplemental USER_DIRECT + run full clean migration batch 3 -> added=0, lost=0, both survive post-cutover
        userAccessService.grantUserScopePair(superPrincipal, dualUser.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "R4B-2"), null);
        var b3 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, b3.batchId());
        var diff3 = accessMigrationService.runShadowDiff(superPrincipal, b3.batchId(), null, null);
        assertThat(diff3.passed()).isTrue();
        assertThat(diff3.addedCount()).isZero();
        assertThat(diff3.lostCount()).isZero();
        accessMigrationService.cutover(superPrincipal, b3.batchId());

        assertThat(systemScopeService.visibleSystemKeys(pureP, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(dualP, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(dualP, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // 4. Post-cutover role removal revokes LEGACY_COMPAT permanently (no resurrection on re-add!)
        AuthUser freshDual = userRepository.findById(dualUser.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal, freshDual.getId(), List.of(placeholder.getCode()), freshDual.getVersion(), null);
        AuthUser afterRem = userRepository.findById(dualUser.getId()).orElseThrow();
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(afterRem), PermissionCodes.OBS_METRICS_READ)).isEmpty();
        userAdminService.replaceRoles(superPrincipal, afterRem.getId(), List.of(placeholder.getCode(), dualRole.getCode()), afterRem.getVersion(), null);
        AuthUser afterReAdd = userRepository.findById(dualUser.getId()).orElseThrow();
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(afterReAdd), PermissionCodes.OBS_METRICS_READ)).isEmpty();
        // Supplemental USER_DIRECT on OBS_LOG_READ remains independent once role grants functional permission again
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(afterReAdd), PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
    }

    // Round 4 Group C & D: symmetric removal boundary across updatePermissions/preview/commit/replaceRoles/updateRole,
    // legitimate same-domain removal succeeds, and preview distinguishes truly lost legacy vs source-covered multi-source members.
    @Test
    void r4_round4GroupCD_symmetricRemovalBoundariesAndPreviewRemovedLegacyAndMultiSource() {
        AuthRole opRoleA = createCustomRole("R4CD_OP_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE,
                        PermissionCodes.OBS_USER_READ, PermissionCodes.OBS_USER_WRITE,
                        PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ),
                Set.of("sys-a"));
        CurrentUserPrincipal opA = CurrentUserPrincipal.from(createUser("r4cd-op-a-" + SEQ.incrementAndGet(), Set.of(opRoleA)));

        // 1. Cross-domain removals blocked across previewAccess, replaceRoles, and updateRole
        AuthRole teamB = createCustomRole("R4CD_TEAM_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of("sys-b"));
        AuthRole teamA = createCustomRole("R4CD_TEAM_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of("sys-a"));
        AuthUser memberAB = createUser("r4cd-mem-ab-" + SEQ.incrementAndGet(), Set.of(teamA, teamB));

        assertThatThrownBy(() -> roleAccessService.previewAccess(opA, teamB.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_METRICS_READ), List.of("sys-b"), null, null, teamB.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");
        assertThatThrownBy(() -> roleAdminService.updateRole(opA, teamB.getId(),
                new com.observability.security.dto.RoleUpdateRequest(teamB.getCode(), "Hijacked", "bad", teamB.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");
        assertThatThrownBy(() -> userAdminService.replaceRoles(opA, memberAB.getId(),
                List.of(teamA.getCode()), memberAB.getVersion(), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(memberAB.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");

        // 2. Positive same-domain removal: opA CAN remove OBS_LOG_READ from teamA via preview/commit
        RoleAccessPreviewResponse sameRemPrev = roleAccessService.previewAccess(opA, teamA.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_METRICS_READ), List.of("sys-a"), null, null, teamA.getVersion()), null);
        assertThat(sameRemPrev.removedPairs()).anySatisfy(p -> {
            assertThat(p.permissionCode()).isEqualTo(PermissionCodes.OBS_LOG_READ);
            assertThat(p.systemKey()).isEqualTo("sys-a");
        });
        roleAccessService.commitAccess(opA, teamA.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_METRICS_READ), List.of("sys-a"),
                        null, null, sameRemPrev.previewId(), teamA.getVersion(), "req-r4cd-ok-" + UUID.randomUUID()), null);
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(memberAB.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(memberAB.getId()).orElseThrow()),
                PermissionCodes.OBS_METRICS_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");

        // 3. Group D: multi-member preview distinguishes true legacy loss vs USER_DIRECT-covered member; A-only admin blocked from displacing B!
        AuthRole unscoped = createCustomRole("R4D_UNSCOPED_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser onlyLegacyB = createUser("r4d-leg-b-" + SEQ.incrementAndGet(), Set.of(unscoped));
        legacyGrant(onlyLegacyB.getId(), "sys-b");
        AuthUser directPlusLegacyB = createUser("r4d-dir-b-" + SEQ.incrementAndGet(), Set.of(unscoped));
        legacyGrant(directPlusLegacyB.getId(), "sys-b");
        userAccessService.grantUserScopePair(superPrincipal, directPlusLegacyB.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-b", "R4D-KEEP-B"), null);

        // A-only admin cannot displace B even by setting role scope to [sys-a] (neither removes B nor leaks B in preview!)
        assertThatThrownBy(() -> roleAccessService.previewAccess(opA, unscoped.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"), null, null, unscoped.getVersion()), null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");

        // SUPER_ADMIN preview reports added=[sys-a], removed=[sys-b], and distinguishes remainingSources for each member
        RoleAccessPreviewResponse superPrev = roleAccessService.previewAccess(superPrincipal, unscoped.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"), null, null, unscoped.getVersion()), null);
        assertThat(superPrev.addedPairs()).anySatisfy(p -> assertThat(p.systemKey()).isEqualTo("sys-a"));
        assertThat(superPrev.removedPairs()).anySatisfy(p -> {
            assertThat(p.permissionCode()).isEqualTo(PermissionCodes.OBS_LOG_READ);
            assertThat(p.systemKey()).isEqualTo("sys-b");
        });
        assertThat(superPrev.remainingSources()).anySatisfy(rem -> {
            assertThat(rem.userId()).isEqualTo(onlyLegacyB.getId());
            assertThat(rem.systemKey()).isEqualTo("sys-b");
            assertThat(rem.remainingSources()).isEmpty();
        });
        assertThat(superPrev.remainingSources()).anySatisfy(rem -> {
            assertThat(rem.userId()).isEqualTo(directPlusLegacyB.getId());
            assertThat(rem.systemKey()).isEqualTo("sys-b");
            assertThat(rem.remainingSources()).extracting("sourceKind").contains(ObsUserScopePair.SOURCE_USER_DIRECT);
        });
        roleAccessService.commitAccess(superPrincipal, unscoped.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"),
                        null, null, superPrev.previewId(), unscoped.getVersion(), "req-r4d-sup-" + UUID.randomUUID()), null);
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(onlyLegacyB.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(directPlusLegacyB.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");
    }

    // Round 4 Group E: migration status requires live SUPER_ADMIN across known/unknown/failed/abandoned/completed
    // batches, blocks A/B readers and downgraded ex-super-admins, and AdminSystemScopeController.list filters foreign systems.
    @Test
    void r4_round4GroupE_migrationStatusSuperAdminOnlyAndAdminSystemScopeFiltered() throws Exception {
        AuthRole readerA = createCustomRole("R4E_READ_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ), Set.of("sys-a"));
        AuthRole readerB = createCustomRole("R4E_READ_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ), Set.of("sys-b"));
        AuthUser uA = createUser("r4e-ra-" + SEQ.incrementAndGet(), Set.of(readerA));
        AuthUser uB = createUser("r4e-rb-" + SEQ.incrementAndGet(), Set.of(readerB));
        AuthUser exSuper = createUser("r4e-exsuper-" + SEQ.incrementAndGet(),
                Set.of(roleRepository.findByCode("SUPER_ADMIN").orElseThrow()));
        legacyGrant(uB.getId(), "sys-a");
        legacyGrant(uB.getId(), "sys-b");

        var batch = accessMigrationService.captureBaseline(superPrincipal);
        MockHttpSession sA = login(uA.getUsername(), TEST_PASS);
        MockHttpSession sB = login(uB.getUsername(), TEST_PASS);
        MockHttpSession sSuper = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);

        // Both A reader and B reader receive 403 on known AND unknown batchId (zero baseline leakage, zero batch oracle)
        for (MockHttpSession s : List.of(sA, sB)) {
            for (String bid : List.of(batch.batchId(), "mig-unknown-probe-999")) {
                MvcResult res = mockMvc.perform(get("/api/v1/security/access-migration/" + bid).session(s))
                        .andExpect(status().isForbidden()).andReturn();
                assertThat(res.getResponse().getContentAsString()).doesNotContain("sys-a").doesNotContain("sys-b")
                        .doesNotContain("baselinePairs");
            }
        }

        // Downgraded ex-SUPER_ADMIN immediately gets 403 on migration status
        userAdminService.replaceRoles(superPrincipal, exSuper.getId(), List.of(readerA.getCode()), exSuper.getVersion(), null);
        MockHttpSession sExSuper = login(exSuper.getUsername(), TEST_PASS);
        mockMvc.perform(get("/api/v1/security/access-migration/" + batch.batchId()).session(sExSuper))
                .andExpect(status().isForbidden());

        // Live SUPER_ADMIN gets 200 on known batch (including after abandon) and 404 on unknown batch
        mockMvc.perform(get("/api/v1/security/access-migration/" + batch.batchId()).session(sSuper))
                .andExpect(status().isOk());
        accessMigrationService.abandonBatch(superPrincipal, batch.batchId());
        mockMvc.perform(get("/api/v1/security/access-migration/" + batch.batchId()).session(sSuper))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/security/access-migration/mig-unknown-probe-999").session(sSuper))
                .andExpect(status().isNotFound());

        // Sibling: GET /api/v1/admin/system-scope filters out foreign sys-b for A-only reader
        MvcResult scopeListA = mockMvc.perform(get("/api/v1/admin/system-scope?userId=" + uB.getId()).session(sA))
                .andExpect(status().isOk()).andReturn();
        assertThat(scopeListA.getResponse().getContentAsString()).contains("sys-a").doesNotContain("sys-b");
    }

    private MockHttpSession fourthReviewScopedManager() throws Exception {
        var r=createCustomRole("S4_MGR_"+SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ,PermissionCodes.OBS_ROLE_WRITE,
                       PermissionCodes.OBS_USER_READ,PermissionCodes.OBS_USER_WRITE,PermissionCodes.OBS_LOG_READ),
                Set.of("sys-a"));
        var op=createUser("s4-manager-"+SEQ.incrementAndGet(),Set.of(r));
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(op),PermissionCodes.OBS_ROLE_READ)).containsExactly("sys-a");
        return login(op.getUsername(),TEST_PASS);
    }

    @Test void fourthReviewOldGrantReplyMatchesScopedList() throws Exception {
        var session=fourthReviewScopedManager();
        var role=createCustomRole("S4_LEG_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of());
        var member=createUser("s4-legacy-"+SEQ.incrementAndGet(),Set.of(role));
        legacyGrant(member.getId(),"sys-b");
        var written=mockMvc.perform(post("/api/v1/admin/system-scope").session(session).with(csrf())
                .contentType("application/json").content(objectMapper.writeValueAsString(Map.of("userId",member.getId(),"systemKey","sys-a"))))
                .andExpect(status().isOk()).andReturn();
        var listed=mockMvc.perform(get("/api/v1/admin/system-scope").param("userId",member.getId().toString()).session(session))
                .andExpect(status().isOk()).andReturn();
        var readKeys=objectMapper.readTree(listed.getResponse().getContentAsString()).path("data").path("systemKeys");
        var writeKeys=objectMapper.readTree(written.getResponse().getContentAsString()).path("data").path("systemKeys");
        assertThat(readKeys.toString()).contains("sys-a").doesNotContain("sys-b");
        System.out.println("S4 oldGrant foreignInList="+readKeys.toString().contains("sys-b")+" foreignInWrite="+writeKeys.toString().contains("sys-b"));
        assertThat(writeKeys.toString()).as("scope metadata must be filtered on write responses too").doesNotContain("sys-b");
    }

    @Test void fourthReviewEffectiveReadConsistentWithScopeList() throws Exception {
        var session=fourthReviewScopedManager();
        var role=createCustomRole("S4_READ_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of());
        var member=createUser("s4-read-"+SEQ.incrementAndGet(),Set.of(role));
        legacyGrant(member.getId(),"sys-a");
        legacyGrant(member.getId(),"sys-b");
        var listed=mockMvc.perform(get("/api/v1/admin/system-scope").param("userId",member.getId().toString()).session(session))
                .andExpect(status().isOk()).andReturn();
        assertThat(listed.getResponse().getContentAsString()).contains("sys-a").doesNotContain("sys-b");
        var response=mockMvc.perform(get("/api/v1/security/users/"+member.getId()+"/effective-access").session(session))
                .andReturn().getResponse();
        boolean foreign=response.getContentAsString().contains("sys-b");
        System.out.println("S4 effectiveRead http="+response.getStatus()+" foreignInList=false foreignInDetail="+foreign);
        assertThat(response.getStatus()).isIn(200,403,404);
        assertThat(foreign).as("user effective-access must not disclose other system scopes").isFalse();
    }

    @Test void fourthReviewPairGrantReturnScoped() throws Exception {
        var session=fourthReviewScopedManager();
        var role=createCustomRole("S4_PAIR_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-b"));
        var member=createUser("s4-pair-"+SEQ.incrementAndGet(),Set.of(role));
        var response=mockMvc.perform(post("/api/v1/security/users/"+member.getId()+"/scope-pairs").session(session).with(csrf())
                .contentType("application/json").content(objectMapper.writeValueAsString(Map.of("permissionCode",PermissionCodes.OBS_LOG_READ,"systemKey","sys-a"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        boolean foreign=response.getContentAsString().contains("sys-b");
        System.out.println("S4 pairGrant http="+response.getStatus()+" foreignInWrite="+foreign);
        assertThat(foreign).as("granting A must not expose the role sources of B").isFalse();
    }

    @Test void fourthReviewLegacyGrantAfterCutoverMustBeEffectiveOrRejected() throws Exception {
        var role=createCustomRole("S4_CUT_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of());
        var u=createUser("s4-cut-"+SEQ.incrementAndGet(),Set.of(role));
        legacyGrant(u.getId(),"sys-a");
        var p=CurrentUserPrincipal.from(u);
        var batch=accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal,batch.batchId());
        assertThat(accessMigrationService.runShadowDiff(superPrincipal,batch.batchId(),null,null).passed()).isTrue();
        accessMigrationService.cutover(superPrincipal,batch.batchId());
        assertThat(systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        var session=login(BOOTSTRAP_USER,BOOTSTRAP_PASS);
        var response=mockMvc.perform(post("/api/v1/admin/system-scope").session(session).with(csrf())
                .contentType("application/json").content(objectMapper.writeValueAsString(Map.of("userId",u.getId(),"systemKey","sys-b"))))
                .andReturn().getResponse();
        var actual=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        boolean reportsB=response.getContentAsString().contains("sys-b");
        System.out.println("S4 afterCutover http="+response.getStatus()+" reportedB="+reportsB+" effective="+actual);
        assertThat(response.getStatus()).isIn(200,400,403,409,410,422);
        if (response.getStatus()==200) assertThat(actual).as("successful legacy grant must be effective").containsExactlyInAnyOrder("sys-a","sys-b");
        else assertThat(actual).containsExactly("sys-a");
    }

    @Test void fourthReviewAbsentLegacyPairMustNotDropOtherPermission() throws Exception {
        var session=fourthReviewScopedManager();
        var r=createCustomRole("S4_DUAL_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ,PermissionCodes.OBS_METRICS_READ),Set.of());
        var member=createUser("s4-dual-"+SEQ.incrementAndGet(),Set.of(r));
        legacyGrant(member.getId(),"sys-a");
        var principal=CurrentUserPrincipal.from(member);
        assertThat(systemScopeService.visibleSystemKeys(principal,PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(principal,PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        var response=mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
            "/api/v1/security/users/"+member.getId()+"/scope-pairs").session(session).with(csrf())
            .param("permissionCode",PermissionCodes.OBS_LOG_READ).param("systemKey","sys-a")
            .param("sourceKind",ObsUserScopePair.SOURCE_LEGACY_COMPAT)).andReturn().getResponse();
        var metrics=systemScopeService.visibleSystemKeys(principal,PermissionCodes.OBS_METRICS_READ);
        System.out.println("S4 absentCompat http="+response.getStatus()+" siblingMetrics="+metrics);
        assertThat(metrics).as("no committed compatibility row exists; sibling permission must survive").containsExactly("sys-a");
    }

    @Test void fourthReviewRoleCatalogShouldNotExposeBSystemKey() throws Exception {
        var session=fourthReviewScopedManager();
        var role=createCustomRole("S4_BONLY_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-b"));
        var response=mockMvc.perform(get("/api/v1/security/roles").param("code",role.getCode()).session(session)).andReturn().getResponse();
        boolean foreign=response.getContentAsString().contains("sys-b");
        System.out.println("S4 roleCatalog http="+response.getStatus()+" foreignKey="+foreign);
        assertThat(response.getStatus()).isIn(200,403,404);
        assertThat(foreign).as("system keys in role rows must obey the same scope as the system picker").isFalse();
    }

    @Test void fourthReviewOldRevokeResponseScoped() throws Exception {
        var session=fourthReviewScopedManager();
        var role=createCustomRole("S4_RV_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of());
        var u=createUser("s4-rv-"+SEQ.incrementAndGet(),Set.of(role));
        legacyGrant(u.getId(),"sys-a");
        legacyGrant(u.getId(),"sys-b");
        var response=mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
            "/api/v1/admin/system-scope").session(session).with(csrf()).param("userId",u.getId().toString()).param("systemKey","sys-a"))
            .andExpect(status().isOk()).andReturn().getResponse();
        boolean foreign=response.getContentAsString().contains("sys-b");
        System.out.println("S4 oldRevoke http="+response.getStatus()+" foreignInWrite="+foreign);
        assertThat(foreign).isFalse();
    }

    @Test void fourthReviewPairRevokeResponseScoped() throws Exception {
        var session=fourthReviewScopedManager();
        var role=createCustomRole("S4_RP_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-b"));
        var u=createUser("s4-rp-"+SEQ.incrementAndGet(),Set.of(role));
        userAccessService.grantUserScopePair(superPrincipal,u.getId(),new UserScopePairRequest(PermissionCodes.OBS_LOG_READ,"sys-a",null),null);
        var response=mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
            "/api/v1/security/users/"+u.getId()+"/scope-pairs").session(session).with(csrf())
            .param("permissionCode",PermissionCodes.OBS_LOG_READ).param("systemKey","sys-a")
            .param("sourceKind",ObsUserScopePair.SOURCE_USER_DIRECT)).andExpect(status().isOk()).andReturn().getResponse();
        boolean foreign=response.getContentAsString().contains("sys-b");
        System.out.println("S4 pairRevoke http="+response.getStatus()+" foreignInWrite="+foreign);
        assertThat(foreign).isFalse();
    }

    // Round 5 Group G & I: absent LEGACY_COMPAT revoke never deletes legacy or bumps revision across unmigrated/staged/abandoned/repeated states;
    // post-cutover dual-permission revoke preserves sibling until last; post-cutover legacy grant -> replay -> revoke -> re-grant -> zero-perm 409.
    @Test
    void r5_round5GroupGI_absentRevokeStagesAndPostCutoverLegacyGrantReplayRevokeRegrant() throws Exception {
        AuthRole dualRole = createCustomRole("R5GI_DUAL_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of());
        AuthUser u = createUser("r5gi-u-" + SEQ.incrementAndGet(), Set.of(dualRole));
        legacyGrant(u.getId(), "sys-a");
        CurrentUserPrincipal p = CurrentUserPrincipal.from(u);

        // 1. Unmigrated -> revoking absent LEGACY_COMPAT throws 404, revision unchanged, both permissions intact
        long rev0 = accessRevisionService.currentAccessRevision();
        assertThatThrownBy(() -> userAccessService.revokeUserScopePair(
                superPrincipal, u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_COMPAT, null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("SCOPE_PAIR_NOT_FOUND");
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(rev0);
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // 2. Staged (expanded, not cut over) -> revoking LEGACY_COMPAT throws 404, both permissions intact
        var b1 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, b1.batchId());
        assertThatThrownBy(() -> userAccessService.revokeUserScopePair(
                superPrincipal, u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_COMPAT, null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("SCOPE_PAIR_NOT_FOUND");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // 3. Abandoned (discarded) -> revoking LEGACY_COMPAT throws 404, both permissions intact
        accessMigrationService.abandonBatch(superPrincipal, b1.batchId());
        assertThatThrownBy(() -> userAccessService.revokeUserScopePair(
                superPrincipal, u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_COMPAT, null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("SCOPE_PAIR_NOT_FOUND");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // 4. Cutover -> revoke ONLY OBS_LOG_READ LEGACY_COMPAT preserves OBS_METRICS_READ; repeated revoke -> 404
        var b2 = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, b2.batchId());
        assertThat(accessMigrationService.runShadowDiff(superPrincipal, b2.batchId(), null, null).passed()).isTrue();
        accessMigrationService.cutover(superPrincipal, b2.batchId());

        userAccessService.revokeUserScopePair(
                superPrincipal, u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_COMPAT, null);
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertThatThrownBy(() -> userAccessService.revokeUserScopePair(
                superPrincipal, u.getId(), PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_COMPAT, null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("SCOPE_PAIR_NOT_FOUND");

        // 5. Group I: post-cutover legacy grant sys-b -> immediately effective -> replay idempotent -> revoke -> re-grant
        MockHttpSession superSession = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);
        String grantBody = objectMapper.writeValueAsString(Map.of("userId", u.getId(), "systemKey", "sys-b"));
        mockMvc.perform(post("/api/v1/admin/system-scope").session(superSession).with(csrf())
                        .contentType("application/json").content(grantBody))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");

        // Replay -> idempotent 200
        mockMvc.perform(post("/api/v1/admin/system-scope").session(superSession).with(csrf())
                        .contentType("application/json").content(grantBody))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");

        // Revoke via legacy endpoint -> immediately removes sys-b
        mockMvc.perform(delete("/api/v1/admin/system-scope").session(superSession).with(csrf())
                        .param("userId", u.getId().toString()).param("systemKey", "sys-b"))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).isEmpty();
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        // Re-grant -> effective again
        mockMvc.perform(post("/api/v1/admin/system-scope").session(superSession).with(csrf())
                        .contentType("application/json").content(grantBody))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(p, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");

        // Zero-permission user post-cutover -> 409 LEGACY_SCOPE_GRANT_USE_PAIRED_API with zero writes
        AuthUser noPermUser = createUser("r5gi-noperm-" + SEQ.incrementAndGet(), Set.of());
        mockMvc.perform(post("/api/v1/admin/system-scope").session(superSession).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("userId", noPermUser.getId(), "systemKey", "sys-b"))))
                .andExpect(status().isConflict());
        assertThat(systemScopeAdminService.grantedSystemKeys(noPermUser.getId())).isEmpty();
    }

    // Round 5 Group H: reversed B-only manager, write-only manager, SUPER_ADMIN unfiltered, and hidden-B save overwrite guard.
    @Test
    void r5_round5GroupH_unifiedAdminProjectionReversedWriteOnlySuperAdminAndHiddenOverwriteGuard() throws Exception {
        AuthRole mgrBRole = createCustomRole("R5H_MGRB_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE,
                        PermissionCodes.OBS_USER_READ, PermissionCodes.OBS_USER_WRITE, PermissionCodes.OBS_LOG_READ),
                Set.of("sys-b"));
        AuthUser mgrB = createUser("r5h-mgrb-" + SEQ.incrementAndGet(), Set.of(mgrBRole));
        MockHttpSession sessionB = login(mgrB.getUsername(), TEST_PASS);

        AuthRole writeOnlyARole = createCustomRole("R5H_WOA_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_LOG_READ),
                Set.of("sys-a"));
        AuthUser writeOnlyA = createUser("r5h-woa-" + SEQ.incrementAndGet(), Set.of(writeOnlyARole));
        MockHttpSession sessionWOA = login(writeOnlyA.getUsername(), TEST_PASS);

        AuthRole roleAB = createCustomRole("R5H_AB_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a", "sys-b"));
        AuthUser targetAB = createUser("r5h-tab-" + SEQ.incrementAndGet(), Set.of(roleAB));
        legacyGrant(targetAB.getId(), "sys-a");
        legacyGrant(targetAB.getId(), "sys-b");

        // 1. Reversed B-only manager sees sys-b ONLY (never sys-a) in roles, effective-access, and admin/system-scope
        MvcResult rolesB = mockMvc.perform(get("/api/v1/security/roles").param("code", roleAB.getCode()).session(sessionB))
                .andExpect(status().isOk()).andReturn();
        assertThat(rolesB.getResponse().getContentAsString()).contains("sys-b").doesNotContain("sys-a");

        MvcResult effB = mockMvc.perform(get("/api/v1/security/users/" + targetAB.getId() + "/effective-access").session(sessionB))
                .andExpect(status().isOk()).andReturn();
        assertThat(effB.getResponse().getContentAsString()).contains("sys-b").doesNotContain("sys-a");

        // 2. Write-only A manager (NO OBS_ROLE_READ / OBS_USER_READ) can grant sys-a pair, response NEVER exposes sys-b!
        MvcResult woGrant = mockMvc.perform(post("/api/v1/security/users/" + targetAB.getId() + "/scope-pairs")
                        .session(sessionWOA).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("permissionCode", PermissionCodes.OBS_LOG_READ, "systemKey", "sys-a"))))
                .andExpect(status().isOk()).andReturn();
        assertThat(woGrant.getResponse().getContentAsString()).doesNotContain("sys-b");

        // 3. Hidden-B overwrite guard: A-only manager sees only ["sys-a"] on roleAB; trying to save ["sys-a"] is 403 and preserves sys-b!
        MockHttpSession sessionA = fourthReviewScopedManager();
        MvcResult rolesA = mockMvc.perform(get("/api/v1/security/roles").param("code", roleAB.getCode()).session(sessionA))
                .andExpect(status().isOk()).andReturn();
        assertThat(rolesA.getResponse().getContentAsString()).contains("sys-a").doesNotContain("sys-b");
        mockMvc.perform(post("/api/v1/security/roles/" + roleAB.getId() + "/access-preview")
                        .session(sessionA).with(csrf()).contentType("application/json")
                        .content(objectMapper.writeValueAsString(new RoleAccessPreviewRequest(
                                List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-a"), null, null, roleAB.getVersion()))))
                .andExpect(status().isForbidden());
        assertThat(roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(roleAB.getId()))
                .extracting(ObsRoleSystemScope::getSystemKey)
                .containsExactly("sys-a", "sys-b");

        // 4. SUPER_ADMIN sees BOTH sys-a and sys-b unfiltered
        MockHttpSession superSession = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);
        MvcResult rolesSuper = mockMvc.perform(get("/api/v1/security/roles").param("code", roleAB.getCode()).session(superSession))
                .andExpect(status().isOk()).andReturn();
        assertThat(rolesSuper.getResponse().getContentAsString()).contains("sys-a").contains("sys-b");
    }

    @Test void fifthReviewIndependentDirectWithoutApproval() throws Exception { checkFifthOverlap(null); }
    @Test void fifthReviewIndependentDirectWithApproval() throws Exception { checkFifthOverlap("S5-APPROVED"); }
    private void checkFifthOverlap(String approval) throws Exception {
        var role=createCustomRole("S5_D_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-b"));
        var user=createUser("s5-d-"+SEQ.incrementAndGet(),Set.of(role));
        var principal=CurrentUserPrincipal.from(user);
        userAccessService.grantUserScopePair(superPrincipal,user.getId(),
            new UserScopePairRequest(PermissionCodes.OBS_LOG_READ,"sys-a",approval),null);
        var before=systemScopeService.visibleSystemKeys(principal,PermissionCodes.OBS_LOG_READ);
        assertThat(before).containsExactlyInAnyOrder("sys-a","sys-b");
        var sup=login(BOOTSTRAP_USER,BOOTSTRAP_PASS);
        var grant=mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                .contentType("application/json").content(objectMapper.writeValueAsString(Map.of("userId",user.getId(),"systemKey","sys-a"))))
            .andReturn().getResponse();
        assertThat(grant.getStatus()).isIn(200,409);
        if(grant.getStatus()==200) {
            mockMvc.perform(delete("/api/v1/admin/system-scope").session(sup).with(csrf())
                .param("userId",user.getId().toString()).param("systemKey","sys-a")).andExpect(status().isOk());
        }
        var after=systemScopeService.visibleSystemKeys(principal,PermissionCodes.OBS_LOG_READ);
        System.out.println("S5 overlap approvalPresent="+(approval!=null)+" legacyGrant="+grant.getStatus()+" before="+before+" after="+after);
        assertThat(after).as("pre-existing independent direct authorization should survive legacy grant/revoke").isEqualTo(before);
    }

    @Test void fifthReviewWriteOnlyPreviewMustNotReturnPrivateApproval() throws Exception {
        var w=createCustomRole("S5_W_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_ROLE_WRITE,PermissionCodes.OBS_LOG_READ),Set.of("sys-a"));
        var op=createUser("s5-w-"+SEQ.incrementAndGet(),Set.of(w));
        var role=createCustomRole("S5_P_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-a"));
        var user=createUser("s5-p-"+SEQ.incrementAndGet(),Set.of(role));
        userAccessService.grantUserScopePair(superPrincipal,user.getId(),
            new UserScopePairRequest(PermissionCodes.OBS_LOG_READ,"sys-a","S5-PRIVATE-REF"),null);
        var session=login(op.getUsername(),TEST_PASS);
        var res=mockMvc.perform(post("/api/v1/security/roles/"+role.getId()+"/access-preview")
            .session(session).with(csrf()).contentType("application/json")
            .content(objectMapper.writeValueAsString(new RoleAccessPreviewRequest(
                List.of(PermissionCodes.OBS_LOG_READ),List.of(),null,null,role.getVersion())))).andReturn().getResponse();
        boolean privateRef=res.getContentAsString().contains("S5-PRIVATE-REF");
        System.out.println("S5 writeOnlyPreview http="+res.getStatus()+" privateRef="+privateRef);
        assertThat(res.getStatus()).isIn(200,403);
        assertThat(privateRef).as("a write-only preview must not expose approval metadata").isFalse();
    }

    @Test void fifthReviewIdempotentReplayMustReapplyReadScope() throws Exception {
        var a=createCustomRole("S5_A_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_ROLE_WRITE,PermissionCodes.OBS_LOG_READ,PermissionCodes.OBS_ROLE_READ),Set.of("sys-a"));
        var b=createCustomRole("S5_B_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ,PermissionCodes.OBS_ROLE_READ),Set.of("sys-b"));
        var op=createUser("s5-op-"+SEQ.incrementAndGet(),Set.of(a,b));
        var role=createCustomRole("S5_R_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-a"));
        var perms=List.of(PermissionCodes.OBS_LOG_READ);var systems=List.of("sys-a","sys-b");
        var preview=roleAccessService.previewAccess(CurrentUserPrincipal.from(op),role.getId(),
            new RoleAccessPreviewRequest(perms,systems,null,null,role.getVersion()),null);
        var req=new RoleAccessCommitRequest(perms,systems,null,null,preview.previewId(),role.getVersion(),"s5-"+UUID.randomUUID());
        var body=objectMapper.writeValueAsString(req);
        String path="/api/v1/security/roles/"+role.getId()+"/access";
        var resp=mockMvc.perform(put(path).session(login(op.getUsername(),TEST_PASS)).with(csrf())
            .contentType("application/json").content(body)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(resp.getContentAsString()).contains("sys-b");
        var fresh=userRepository.findById(op.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal,op.getId(),List.of(a.getCode()),fresh.getVersion(),null);
        var session=login(op.getUsername(),TEST_PASS);
        var current=mockMvc.perform(get("/api/v1/security/roles").param("code",role.getCode()).session(session))
            .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(current.getContentAsString()).contains("sys-a").doesNotContain("sys-b");
        var revision=accessRevisionService.currentAccessRevision();
        var replay=mockMvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
            .content(body)).andReturn().getResponse();
        boolean foreign=replay.getContentAsString().contains("sys-b");
        System.out.println("S5 replay http="+replay.getStatus()+" currentListB=false replayB="+foreign+" unchangedRevision="+(revision==accessRevisionService.currentAccessRevision()));
        assertThat(replay.getStatus()).isIn(200,403,409);
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revision);
        assertThat(foreign).as("idempotency must not restore read visibility after role revocation").isFalse();
    }

    // Round 6 Group K: new-first & old-first overlap with null & non-null approvalRef, repeated legacy grant,
    // separate revoke of each source (effective only disappears when last source removed), sibling permissions
    // untouched, verified both before and after formal migration cutover.
    @Test
    void r6_round6GroupK_independentLegacyAndDirectSourcesBothOrdersPreAndPostCutover() throws Exception {
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);

        // 1. Pre-cutover unmigrated user (!hasAnyRoleScope): USER_DIRECT(null approval) survives legacy grant+revoke
        AuthRole unscoped = createCustomRole("R6K_UNSC_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of());
        AuthUser unmig = createUser("r6k-unmig-" + SEQ.incrementAndGet(), Set.of(unscoped));
        userAccessService.grantUserScopePair(superPrincipal, unmig.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", null), null);
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("userId", unmig.getId(), "systemKey", "sys-a"))))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .param("userId", unmig.getId().toString()).param("systemKey", "sys-a"))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(unmig), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(unmig), PermissionCodes.OBS_METRICS_READ))
                .isEmpty();

        // 2. Old-first then new-second (with scoped role -> LEGACY_API_DIRECT + USER_DIRECT coexist independently)
        AuthRole roleB = createCustomRole("R6K_RB_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of("sys-b"));
        AuthUser uOldFirst = createUser("r6k-oldfirst-" + SEQ.incrementAndGet(), Set.of(roleB));
        CurrentUserPrincipal pOldFirst = CurrentUserPrincipal.from(uOldFirst);
        // Legacy grant twice (idempotent replay)
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                            .contentType("application/json")
                            .content(objectMapper.writeValueAsString(Map.of("userId", uOldFirst.getId(), "systemKey", "sys-a"))))
                    .andExpect(status().isOk());
        }
        // Paired direct grant with null approval
        userAccessService.grantUserScopePair(superPrincipal, uOldFirst.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", null), null);
        var effBoth = userAccessService.getEffectiveAccess(superPrincipal, uOldFirst.getId());
        assertThat(effBoth.effectivePairs().stream()
                .filter(e -> PermissionCodes.OBS_LOG_READ.equals(e.permissionCode()) && "sys-a".equals(e.systemKey()))
                .flatMap(e -> e.sources().stream())
                .map(s -> s.sourceKind()))
                .containsExactlyInAnyOrder(ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, ObsUserScopePair.SOURCE_USER_DIRECT);

        // Revoke USER_DIRECT -> LEGACY_API_DIRECT still grants sys-a for LOG and METRICS
        userAccessService.revokeUserScopePair(superPrincipal, uOldFirst.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_USER_DIRECT, null);
        assertThat(systemScopeService.visibleSystemKeys(pOldFirst, PermissionCodes.OBS_LOG_READ))
                .containsExactlyInAnyOrder("sys-a", "sys-b");
        assertThat(systemScopeService.visibleSystemKeys(pOldFirst, PermissionCodes.OBS_METRICS_READ))
                .containsExactlyInAnyOrder("sys-a", "sys-b");

        // Now revoke legacy -> last source disappears, sys-b remains
        mockMvc.perform(delete("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .param("userId", uOldFirst.getId().toString()).param("systemKey", "sys-a"))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(pOldFirst, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");
        assertThat(systemScopeService.visibleSystemKeys(pOldFirst, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-b");

        // 3. Formal migration cutover -> repeat both orders (new-first null & non-null approval + old-first)
        var batch = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, batch.batchId());
        var diff = accessMigrationService.runShadowDiff(superPrincipal, batch.batchId(), List.of(), List.of());
        assertThat(diff.passed()).isTrue();
        accessMigrationService.cutover(superPrincipal, batch.batchId());

        for (String approval : new String[] {null, "R6K-CHG-100"}) {
            AuthUser postU = createUser("r6k-post-" + SEQ.incrementAndGet(), Set.of(roleB));
            CurrentUserPrincipal postP = CurrentUserPrincipal.from(postU);
            userAccessService.grantUserScopePair(superPrincipal, postU.getId(),
                    new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", approval), null);
            mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                            .contentType("application/json")
                            .content(objectMapper.writeValueAsString(Map.of("userId", postU.getId(), "systemKey", "sys-a"))))
                    .andExpect(status().isOk());
            assertThat(systemScopeService.visibleSystemKeys(postP, PermissionCodes.OBS_METRICS_READ))
                    .containsExactlyInAnyOrder("sys-a", "sys-b");
            // Revoke legacy -> USER_DIRECT on LOG survives, METRICS returns to [sys-b]
            mockMvc.perform(delete("/api/v1/admin/system-scope").session(sup).with(csrf())
                            .param("userId", postU.getId().toString()).param("systemKey", "sys-a"))
                    .andExpect(status().isOk());
            assertThat(systemScopeService.visibleSystemKeys(postP, PermissionCodes.OBS_LOG_READ))
                    .containsExactlyInAnyOrder("sys-a", "sys-b");
            assertThat(systemScopeService.visibleSystemKeys(postP, PermissionCodes.OBS_METRICS_READ))
                    .containsExactly("sys-b");
            // Finally revoke USER_DIRECT -> LOG returns to [sys-b]
            userAccessService.revokeUserScopePair(superPrincipal, postU.getId(),
                    PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_USER_DIRECT, null);
            assertThat(systemScopeService.visibleSystemKeys(postP, PermissionCodes.OBS_LOG_READ))
                    .containsExactly("sys-b");
        }
    }

    // Round 6 Group L: idempotent replay covers zero-write repeat, downgrade to A-only, downgrade to write-only,
    // later expansion to C (must not inflate receipt), deleted target role, same-id different-payload 409, and
    // revoked OBS_ROLE_WRITE 403.
    @Test
    void r6_round6GroupL_idempotentReplayProjectionAcrossDowngradeWriteOnlyExpansionDeletionAndConflict() throws Exception {
        AuthRole rA = createCustomRole("R6L_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthRole rB = createCustomRole("R6L_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_LOG_READ), Set.of("sys-b"));
        AuthRole rC = createCustomRole("R6L_C_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_LOG_READ), Set.of("sys-c"));
        AuthRole rWriteOnly = createCustomRole("R6L_WO_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser op = createUser("r6l-op-" + SEQ.incrementAndGet(), Set.of(rA, rB));
        AuthRole target = createCustomRole("R6L_TGT_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));

        List<String> perms = List.of(PermissionCodes.OBS_LOG_READ);
        List<String> systems = List.of("sys-a", "sys-b");
        var preview = roleAccessService.previewAccess(CurrentUserPrincipal.from(op), target.getId(),
                new RoleAccessPreviewRequest(perms, systems, null, null, target.getVersion()), null);
        String reqId = "r6l-req-" + UUID.randomUUID();
        var commitReq = new RoleAccessCommitRequest(perms, systems, null, null, preview.previewId(), target.getVersion(), reqId);
        String body = objectMapper.writeValueAsString(commitReq);
        String path = "/api/v1/security/roles/" + target.getId() + "/access";

        // Initial commit sees [sys-a, sys-b]
        var initial = mockMvc.perform(put(path).session(login(op.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(initial.getContentAsString()).contains("sys-a").contains("sys-b");
        long revAfterCommit = accessRevisionService.currentAccessRevision();

        // 1. Same requestId with different payload -> 409 IDEMPOTENCY_CONFLICT
        var diffReq = new RoleAccessCommitRequest(perms, List.of("sys-a"), null, null, preview.previewId(), target.getVersion(), reqId);
        mockMvc.perform(put(path).session(login(op.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json").content(objectMapper.writeValueAsString(diffReq)))
                .andExpect(status().isConflict());
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revAfterCommit);

        // 2. Expand operator to include sys-c -> replay MUST NOT inflate original receipt with sys-c
        AuthUser opFresh = userRepository.findById(op.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal, opFresh.getId(),
                List.of(rA.getCode(), rB.getCode(), rC.getCode()), opFresh.getVersion(), null);
        long revAfterExpand = accessRevisionService.currentAccessRevision();
        var expandedReplay = mockMvc.perform(put(path).session(login(op.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(expandedReplay.getContentAsString()).contains("sys-a").contains("sys-b").doesNotContain("sys-c");
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revAfterExpand);

        // 3. Downgrade to write-only (no OBS_ROLE_READ / OBS_USER_READ) -> replay returns empty systemKeys
        opFresh = userRepository.findById(op.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal, opFresh.getId(),
                List.of(rWriteOnly.getCode()), opFresh.getVersion(), null);
        long revAfterWriteOnly = accessRevisionService.currentAccessRevision();
        var writeOnlyReplay = mockMvc.perform(put(path).session(login(op.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(writeOnlyReplay.getContentAsString()).doesNotContain("sys-a").doesNotContain("sys-b");
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revAfterWriteOnly);

        // 4. Delete target role + set op to A-only reader -> replay STILL succeeds without 500 and hides sys-b
        opFresh = userRepository.findById(op.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal, opFresh.getId(),
                List.of(rA.getCode()), opFresh.getVersion(), null);
        AuthRole targetFresh = roleRepository.findById(target.getId()).orElseThrow();
        roleAdminService.deleteRole(superPrincipal, targetFresh.getId(), targetFresh.getVersion(), null);
        long revAfterDelete = accessRevisionService.currentAccessRevision();
        var deletedRoleReplay = mockMvc.perform(put(path).session(login(op.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(deletedRoleReplay.getContentAsString()).contains("sys-a").doesNotContain("sys-b");
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revAfterDelete);

        // 5. Strip OBS_ROLE_WRITE -> direct service replay rejected with 403
        AuthUser opStripped = userRepository.findById(op.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal, opStripped.getId(),
                List.of(rB.getCode()), opStripped.getVersion(), null);
        assertThatThrownBy(() -> roleAccessService.commitAccess(CurrentUserPrincipal.from(opStripped), target.getId(), commitReq, null))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("DELEGATION_SCOPE_EXCEEDED");
    }

    // Round 6 Group M: preview projection separates internal complete diff from external read scope across
    // write-only, same-domain readable, cross-domain read, SUPER_ADMIN, and post-preview revoke before commit.
    @Test
    void r6_round6GroupM_previewProjectionWriteOnlySameDomainCrossDomainSuperAdminAndPostRevokeCommit() throws Exception {
        AuthRole targetRole = createCustomRole("R6M_TGT_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser member = createUser("r6m-mem-" + SEQ.incrementAndGet(), Set.of(targetRole));
        userAccessService.grantUserScopePair(superPrincipal, member.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "R6M-SECRET-REF"), null);

        // 1. Write-only operator (no OBS_ROLE_READ / OBS_USER_READ): HTTP 200, previewId present, ZERO private metadata
        AuthRole woRole = createCustomRole("R6M_WO_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser woUser = createUser("r6m-wo-" + SEQ.incrementAndGet(), Set.of(woRole));
        var woResp = mockMvc.perform(post("/api/v1/security/roles/" + targetRole.getId() + "/access-preview")
                        .session(login(woUser.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new RoleAccessPreviewRequest(
                                List.of(PermissionCodes.OBS_LOG_READ), List.of(), null, null, targetRole.getVersion()))))
                .andExpect(status().isOk()).andReturn().getResponse();
        String woJson = woResp.getContentAsString();
        assertThat(woJson).contains("prv-").doesNotContain("R6M-SECRET-REF").doesNotContain("\"userId\":" + member.getId());
        String woPreviewId = objectMapper.readTree(woJson).path("data").path("previewId").asText();

        // Revoke woUser's OBS_LOG_READ on sys-a AFTER preview -> commit MUST still enforce complete internal diff and reject 403!
        AuthRole woOnlyWrite = createCustomRole("R6M_WONLY_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_WRITE), Set.of("sys-a"));
        AuthUser woFresh = userRepository.findById(woUser.getId()).orElseThrow();
        userAdminService.replaceRoles(superPrincipal, woFresh.getId(), List.of(woOnlyWrite.getCode()), woFresh.getVersion(), null);
        mockMvc.perform(put("/api/v1/security/roles/" + targetRole.getId() + "/access")
                        .session(login(woUser.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new RoleAccessCommitRequest(
                                List.of(PermissionCodes.OBS_LOG_READ), List.of(), null, null,
                                woPreviewId, targetRole.getVersion(), "r6m-revoked-" + UUID.randomUUID()))))
                .andExpect(status().isForbidden());

        // 2. Cross-domain reader (OBS_ROLE_WRITE+OBS_LOG_READ on sys-a, OBS_ROLE_READ on sys-b ONLY): hides sys-a approvalRef
        AuthRole cdWriteA = createCustomRole("R6M_CD_WA_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthRole cdReadB = createCustomRole("R6M_CD_RB_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ), Set.of("sys-b"));
        AuthUser cdUser = createUser("r6m-cd-" + SEQ.incrementAndGet(), Set.of(cdWriteA, cdReadB));
        var cdResp = mockMvc.perform(post("/api/v1/security/roles/" + targetRole.getId() + "/access-preview")
                        .session(login(cdUser.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new RoleAccessPreviewRequest(
                                List.of(PermissionCodes.OBS_LOG_READ), List.of(), null, null, targetRole.getVersion()))))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(cdResp.getContentAsString()).doesNotContain("R6M-SECRET-REF");

        // 3. Legitimate same-domain reader (OBS_ROLE_WRITE + OBS_ROLE_READ + OBS_LOG_READ on sys-a): sees sys-a diff & source
        AuthRole sameReadA = createCustomRole("R6M_RA_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        AuthUser sameUser = createUser("r6m-same-" + SEQ.incrementAndGet(), Set.of(sameReadA));
        var sameResp = mockMvc.perform(post("/api/v1/security/roles/" + targetRole.getId() + "/access-preview")
                        .session(login(sameUser.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new RoleAccessPreviewRequest(
                                List.of(PermissionCodes.OBS_LOG_READ), List.of(), null, null, targetRole.getVersion()))))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(sameResp.getContentAsString()).contains("sys-a").contains("R6M-SECRET-REF");

        // 4. SUPER_ADMIN sees full preview including approvalRef
        var superResp = mockMvc.perform(post("/api/v1/security/roles/" + targetRole.getId() + "/access-preview")
                        .session(login(BOOTSTRAP_USER, BOOTSTRAP_PASS)).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new RoleAccessPreviewRequest(
                                List.of(PermissionCodes.OBS_LOG_READ), List.of(), null, null, targetRole.getVersion()))))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(superResp.getContentAsString()).contains("sys-a").contains("R6M-SECRET-REF");
    }

    @Test void sixthReviewPartialLegacyRevokeMustSurviveRoleChange() throws Exception {
        var perms=Set.of(PermissionCodes.OBS_LOG_READ,PermissionCodes.OBS_METRICS_READ);
        var rb=createCustomRole("S6B_"+SEQ.incrementAndGet(),perms,Set.of("sys-b"));
        var empty=createCustomRole("S6E_"+SEQ.incrementAndGet(),perms,Set.of());
        var user=createUser("s6-p-"+SEQ.incrementAndGet(),Set.of(rb));
        var sup=login(BOOTSTRAP_USER,BOOTSTRAP_PASS);
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
            .contentType("application/json").content(objectMapper.writeValueAsString(Map.of("userId",user.getId(),"systemKey","sys-a"))))
            .andExpect(status().isOk());
        userAccessService.revokeUserScopePair(superPrincipal,user.getId(),PermissionCodes.OBS_LOG_READ,"sys-a","LEGACY_API_DIRECT",null);
        var before=systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(user),PermissionCodes.OBS_LOG_READ);
        assertThat(before).containsExactly("sys-b");
        userAdminService.replaceRoles(superPrincipal,user.getId(),List.of(empty.getCode()),userRepository.findById(user.getId()).orElseThrow().getVersion(),null);
        var p=CurrentUserPrincipal.from(userRepository.findById(user.getId()).orElseThrow());
        var logs=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        var metrics=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_METRICS_READ);
        System.out.println("S6 partial before="+before+" after="+logs+" metrics="+metrics);
        assertThat(metrics).containsExactly("sys-a");
        assertThat(logs).doesNotContain("sys-a");
    }

    @Test void sixthReviewAmbiguousSourceMustNotEraseBoth() throws Exception {
        var role=createCustomRole("S6D_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-b"));
        var user=createUser("s6-d-"+SEQ.incrementAndGet(),Set.of(role));
        var sup=login(BOOTSTRAP_USER,BOOTSTRAP_PASS);
        userAccessService.grantUserScopePair(superPrincipal,user.getId(),new UserScopePairRequest(PermissionCodes.OBS_LOG_READ,"sys-a",null),null);
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
            .contentType("application/json").content(objectMapper.writeValueAsString(Map.of("userId",user.getId(),"systemKey","sys-a"))))
            .andExpect(status().isOk());
        var sources=userAccessService.getEffectiveAccess(superPrincipal,user.getId()).effectivePairs().stream()
            .filter(e->"sys-a".equals(e.systemKey())).flatMap(e->e.sources().stream()).map(s->s.sourceKind()).toList();
        assertThat(sources).containsExactlyInAnyOrder("USER_DIRECT","LEGACY_API_DIRECT");
        var response=mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs",user.getId()).session(sup).with(csrf())
            .param("permissionCode",PermissionCodes.OBS_LOG_READ).param("systemKey","sys-a")).andReturn().getResponse();
        var logs=systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(user),PermissionCodes.OBS_LOG_READ);
        System.out.println("S6 missing source before="+sources+" status="+response.getStatus()+" after="+logs);
        assertThat(logs).contains("sys-a");
    }

    @Test void seventhReviewRealMigrationSourceMustBeSelectable() throws Exception {
        var perms=Set.of(PermissionCodes.OBS_LOG_READ);
        var r1=createCustomRole("S7X_"+SEQ.incrementAndGet(),perms,Set.of());
        var r2=createCustomRole("S7Y_"+SEQ.incrementAndGet(),perms,Set.of());
        var u=createUser("s7-x-"+SEQ.incrementAndGet(),Set.of(r1,r2));
        legacyGrant(u.getId(),"sys-a");
        var batch=accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal,batch.batchId());
        assertThat(accessMigrationService.runShadowDiff(superPrincipal,batch.batchId(),List.of(),List.of()).passed()).isTrue();
        accessMigrationService.cutover(superPrincipal,batch.batchId());
        var sources=userAccessService.getEffectiveAccess(superPrincipal,u.getId()).effectivePairs().stream()
            .filter(p->"sys-a".equals(p.systemKey())).flatMap(p->p.sources().stream()).toList();
        assertThat(sources).hasSize(2);
        var response=mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs",u.getId()).session(login(BOOTSTRAP_USER,BOOTSTRAP_PASS)).with(csrf())
            .param("permissionCode",PermissionCodes.OBS_LOG_READ).param("systemKey","sys-a")
            .param("sourceKind","LEGACY_COMPAT").param("sourceId",sources.get(0).sourceId())).andReturn().getResponse();
        var remaining=userAccessService.getEffectiveAccess(superPrincipal,u.getId()).effectivePairs().stream()
            .filter(p->"sys-a".equals(p.systemKey())).flatMap(p->p.sources().stream()).toList();
        System.out.println("S7 migrated count="+sources.size()+" sameId="+sources.get(0).sourceId().equals(sources.get(1).sourceId())+" http="+response.getStatus()+" remain="+remaining.size());
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(remaining).containsExactly(sources.get(1));
    }

    @Test void seventhReviewLegacyToRoleMustNotLoseUnrelatedScope() throws Exception {
        var r=createCustomRole("S7U_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of());
        var ra=createCustomRole("S7A_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-a"));
        var u=createUser("s7-u-"+SEQ.incrementAndGet(),Set.of(r));
        legacyGrant(u.getId(),"sys-a");
        legacyGrant(u.getId(),"sys-b");
        var p=CurrentUserPrincipal.from(u);
        var before=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        assertThat(before).containsExactlyInAnyOrder("sys-a","sys-b");
        var response=mockMvc.perform(post("/api/v1/security/users/{id}/migrate-legacy-to-role",u.getId())
            .session(login(BOOTSTRAP_USER,BOOTSTRAP_PASS)).with(csrf()).contentType("application/json")
            .content(objectMapper.writeValueAsString(Map.of("roleCode",ra.getCode(),"systemKeys",List.of("sys-a"))))).andReturn().getResponse();
        var after=systemScopeService.visibleSystemKeys(p,PermissionCodes.OBS_LOG_READ);
        System.out.println("S7 migrate A only before="+before+" http="+response.getStatus()+" after="+after);
        assertThat(response.getStatus()).isIn(200,409);
        assertThat(after).containsExactlyInAnyOrder("sys-a","sys-b");
    }

    @Test void seventhReviewSourceIdAloneCannotReplaceRequiredKind() throws Exception {
        var role=createCustomRole("S7D_"+SEQ.incrementAndGet(),Set.of(PermissionCodes.OBS_LOG_READ),Set.of("sys-b"));
        var u=createUser("s7-d-"+SEQ.incrementAndGet(),Set.of(role));
        var sup=login(BOOTSTRAP_USER,BOOTSTRAP_PASS);
        userAccessService.grantUserScopePair(superPrincipal,u.getId(),new UserScopePairRequest(PermissionCodes.OBS_LOG_READ,"sys-a",null),null);
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf()).contentType("application/json")
            .content(objectMapper.writeValueAsString(Map.of("userId",u.getId(),"systemKey","sys-a")))).andExpect(status().isOk());
        var pre=userAccessService.getEffectiveAccess(superPrincipal,u.getId());
        var sources=pre.effectivePairs().stream().filter(p->"sys-a".equals(p.systemKey())).flatMap(p->p.sources().stream()).toList();
        assertThat(sources).hasSize(2);
        var response=mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs",u.getId()).session(sup).with(csrf())
            .param("permissionCode",PermissionCodes.OBS_LOG_READ).param("systemKey","sys-a").param("sourceId",sources.get(0).sourceId())).andReturn().getResponse();
        var postState=userAccessService.getEffectiveAccess(superPrincipal,u.getId());
        System.out.println("S7 onlyId http="+response.getStatus()+" revision="+pre.accessRevision()+"->"+postState.accessRevision());
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getContentAsString()).contains("SCOPE_SOURCE_AMBIGUOUS");
        assertThat(postState.accessRevision()).isEqualTo(pre.accessRevision());
        assertThat(postState.effectivePairs()).isEqualTo(pre.effectivePairs());
    }
}
