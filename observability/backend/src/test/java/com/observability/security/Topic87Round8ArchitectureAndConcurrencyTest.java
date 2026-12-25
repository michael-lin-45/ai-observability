package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessHistoricalAdjudication;
import com.observability.model.ObsAccessMigration;
import com.observability.model.ObsUserScopePair;
import com.observability.model.ObsUserSystemScope;
import com.observability.model.SecurityAuditEvent;
import com.observability.repository.AccessHistoricalAdjudicationRepository;
import com.observability.repository.AccessMigrationRepository;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topic 87 Round 8 architecture guard, post-cutover old-table perturbation & command parity,
 * seeded generative reference model (80 steps), deep Q/R/S variants + duplicate-ID upgrade +
 * stale-revoke protection, persistent historical adjudication lifecycle, and real multi-thread
 * business transaction concurrency.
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
class Topic87Round8ArchitectureAndConcurrencyTest {

    private static final Logger LOG = LoggerFactory.getLogger(Topic87Round8ArchitectureAndConcurrencyTest.class);
    private static final String BOOTSTRAP_USER = "r8-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BOOTSTRAP_PASS = "R8Admin!" + UUID.randomUUID().toString().substring(0, 12);
    private static final String TEST_PASS = "R8User!" + UUID.randomUUID().toString().substring(0, 12);
    private static final AtomicInteger SEQ = new AtomicInteger();

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:r8-arch-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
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
    @Autowired private PairedAccessService pairedAccessService;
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
    // Test 1: Static Architecture Guard + Post-Cutover Old-Table Perturbation + Parity
    // -------------------------------------------------------------------------
    @Test
    void r8_architectureGuardStaticAndPostCutoverOldTablePerturbationAndParity() throws Exception {
        // 1. Static architectural guard: ZERO .java files outside allowlist reference
        //    UserSystemScopeRepository or "obs_user_system_scope" (code/string literals, comments stripped).
        Path sourceRoot = locateMainJavaRoot();
        Set<String> allowExact = Set.of(
                "session/MigrationIntegrityProbe.java",
                "model/ObsUserSystemScope.java",
                "repository/UserSystemScopeRepository.java");
        List<String> violations = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(sourceRoot)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String rel = sourceRoot.relativize(file).toString().replace('\\', '/');
                if (rel.startsWith("security/") || allowExact.contains(rel)) {
                    continue;
                }
                String codeOnly = stripJavaComments(Files.readString(file, StandardCharsets.UTF_8));
                if (codeOnly.contains("UserSystemScopeRepository") || codeOnly.contains("obs_user_system_scope")) {
                    violations.add(rel);
                }
            }
        }
        assertThat(violations)
                .as("Legacy table/repo leaked outside allowlist: %s", violations)
                .isEmpty();

        // 2. Post-cutover old-table perturbation proof.
        Set<String> bothPerms = Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ);
        AuthRole unscopedBoth = createCustomRole("R8_ARCH_U_" + SEQ.incrementAndGet(), bothPerms, Set.of());
        AuthUser u = createUser("r8-arch-u-" + SEQ.incrementAndGet(), Set.of(unscopedBoth));
        legacyGrantRow(u.getId(), "sys-a");

        completeCutoverCleanly();

        // Delete ALL rows from obs_user_system_scope AND insert rogue sys-c row!
        jdbcTemplate.update("DELETE FROM obs_user_system_scope");
        jdbcTemplate.update(
                "INSERT INTO obs_user_system_scope (user_id, system_key, granted_by, created_at) VALUES (?, 'sys-c', 'rogue-sql', CURRENT_TIMESTAMP)",
                u.getId());
        List<String> perturbedSnapshot = rawLegacyTableSnapshot();
        assertThat(perturbedSnapshot).containsExactly(u.getId() + ":sys-c");

        PairedAccessService.EffectiveAccessResolution resolved = pairedAccessService.resolve(u.getId());
        assertThat(resolved.systemsForPermission(PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(resolved.systemsForPermission(PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertThat(resolved.visibleSystemsUnion()).doesNotContain("sys-c");

        CurrentUserPrincipal uPrincipal = CurrentUserPrincipal.from(userRepository.findById(u.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(uPrincipal, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(uPrincipal, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");

        UserEffectiveAccessResponse eff = userAccessService.getEffectiveAccess(superPrincipal, u.getId());
        assertThat(eff.systemsByPermission().get(PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(eff.systemsByPermission().get(PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-a");
        assertThat(eff.legacyDirectSystems()).containsExactly("sys-a");

        assertThat(systemScopeAdminService.grantedSystemKeys(u.getId())).containsExactly("sys-a");

        // SystemScopeAdminService.grant / revoke post-cutover operate purely on obs_user_scope_pair.
        systemScopeAdminService.grant(u.getId(), "sys-b", BOOTSTRAP_USER);
        assertThat(rawLegacyTableSnapshot()).isEqualTo(perturbedSnapshot);
        assertThat(systemScopeAdminService.grantedSystemKeys(u.getId())).containsExactly("sys-a", "sys-b");
        assertThat(systemScopeService.visibleSystemKeys(uPrincipal, PermissionCodes.OBS_LOG_READ))
                .containsExactlyInAnyOrder("sys-a", "sys-b");

        systemScopeAdminService.revoke(u.getId(), "sys-b", BOOTSTRAP_USER);
        assertThat(rawLegacyTableSnapshot()).isEqualTo(perturbedSnapshot);
        assertThat(systemScopeAdminService.grantedSystemKeys(u.getId())).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(uPrincipal, PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");

        // Live HTTP check: rogue sys-c -> 403, authoritative sys-a -> 200.
        MockHttpSession uSession = login(u.getUsername(), TEST_PASS);
        mockMvc.perform(get("/api/v1/logs").param("systemKey", "sys-c").session(uSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/logs").param("systemKey", "sys-a").session(uSession))
                .andExpect(status().isOk());

        // 3. New vs Legacy command parity post-cutover.
        AuthRole logOnly = createCustomRole("R8_PAR_L_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser uNew = createUser("r8-par-new-" + SEQ.incrementAndGet(), Set.of(logOnly));
        AuthUser uLeg = createUser("r8-par-leg-" + SEQ.incrementAndGet(), Set.of(logOnly));
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);

        long revBeforeGrant = accessRevisionService.currentAccessRevision();
        userAccessService.grantUserScopePair(superPrincipal, uNew.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-b", "CHG-PARITY"), null);
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("userId", uLeg.getId(), "systemKey", "sys-b"))))
                .andExpect(status().isOk());
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revBeforeGrant + 2);

        UserEffectiveAccessResponse effNew = userAccessService.getEffectiveAccess(superPrincipal, uNew.getId());
        UserEffectiveAccessResponse effLeg = userAccessService.getEffectiveAccess(superPrincipal, uLeg.getId());
        assertThat(effNew.systemsByPermission()).isEqualTo(effLeg.systemsByPermission());
        assertThat(effNew.systemsByPermission().get(PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");

        assertThat(sourcesForPair(uNew.getId(), PermissionCodes.OBS_LOG_READ, "sys-b"))
                .extracting(AccessSourceDto::sourceKind)
                .containsExactly(ObsUserScopePair.SOURCE_USER_DIRECT);
        assertThat(sourcesForPair(uLeg.getId(), PermissionCodes.OBS_LOG_READ, "sys-b"))
                .extracting(AccessSourceDto::sourceKind)
                .containsExactly(ObsUserScopePair.SOURCE_LEGACY_API_DIRECT);

        mockMvc.perform(get("/api/v1/logs").param("systemKey", "sys-b").session(login(uNew.getUsername(), TEST_PASS)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/logs").param("systemKey", "sys-b").session(login(uLeg.getUsername(), TEST_PASS)))
                .andExpect(status().isOk());

        long revBeforeRevoke = accessRevisionService.currentAccessRevision();
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uNew.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-b")
                        .param("sourceKind", ObsUserScopePair.SOURCE_USER_DIRECT))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .param("userId", String.valueOf(uLeg.getId()))
                        .param("systemKey", "sys-b"))
                .andExpect(status().isOk());
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revBeforeRevoke + 2);

        mockMvc.perform(get("/api/v1/logs").param("systemKey", "sys-b").session(login(uNew.getUsername(), TEST_PASS)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/logs").param("systemKey", "sys-b").session(login(uLeg.getUsername(), TEST_PASS)))
                .andExpect(status().isForbidden());

        assertThat(auditRepository.findAll().stream()
                .filter(e -> "USER_SCOPE_PAIR_REVOKED".equals(e.getAction()) && String.valueOf(uNew.getId()).equals(e.getTargetId()))
                .count()).isEqualTo(1);
        assertThat(auditRepository.findAll().stream()
                .filter(e -> "SYSTEM_SCOPE_REVOKE".equals(e.getAction()) && String.valueOf(uLeg.getId()).equals(e.getTargetId()))
                .count()).isEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // Test 2: Seeded Generative Reference Model (80 Steps, Pre- + Post-Cutover)
    // -------------------------------------------------------------------------
    @Test
    void r8_seededGenerativeReferenceModelSequence() {
        final long seed = 20261225L;
        final int totalSteps = 80;
        final int cutoverStep = 45;
        Random rng = new Random(seed);
        List<String> systems = List.of("sys-a", "sys-b", "sys-c");
        List<String> perms = List.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ);
        List<Set<String>> nonEmptyPermSets = List.of(
                Set.of(PermissionCodes.OBS_LOG_READ),
                Set.of(PermissionCodes.OBS_METRICS_READ),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ));
        List<Set<String>> roleScopeChoices = List.of(
                Set.of(), Set.of("sys-a"), Set.of("sys-b"), Set.of("sys-c"), Set.of("sys-a", "sys-b"));

        SeededAuthOracle oracle = new SeededAuthOracle(new TreeSet<>(systems));

        AuthRole r1 = createCustomRole("R8_GEN_R1_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of("sys-a"));
        AuthRole r2 = createCustomRole("R8_GEN_R2_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ), Set.of());
        AuthRole r3 = createCustomRole("R8_GEN_R3_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-b"));
        List<AuthRole> roleList = List.of(r1, r2, r3);
        Map<Long, String> roleCodeById = new LinkedHashMap<>();
        for (AuthRole r : roleList) {
            Set<String> rPerms = r.getPermissions().stream().map(p -> p.getCode()).collect(Collectors.toSet());
            Set<String> rSys = r.getId().equals(r1.getId()) ? Set.of("sys-a")
                    : r.getId().equals(r3.getId()) ? Set.of("sys-b") : Set.of();
            oracle.registerRole(r.getId(), r.getCode(), rPerms, rSys);
            roleCodeById.put(r.getId(), r.getCode());
        }

        AuthUser u1 = createUser("r8-gen-u1-" + SEQ.incrementAndGet(), Set.of(r1, r2));
        AuthUser u2 = createUser("r8-gen-u2-" + SEQ.incrementAndGet(), Set.of(r2));
        AuthUser u3 = createUser("r8-gen-u3-" + SEQ.incrementAndGet(), Set.of(r2, r3));
        ObsUserSystemScope u2PreLeg = legacyGrantRow(u2.getId(), "sys-a");

        List<AuthUser> users = List.of(u1, u2, u3);
        oracle.registerUser(u1.getId(), u1.getUsername(), true, Set.of(r1.getId(), r2.getId()));
        oracle.registerUser(u2.getId(), u2.getUsername(), true, Set.of(r2.getId()));
        oracle.registerUser(u3.getId(), u3.getUsername(), true, Set.of(r2.getId(), r3.getId()));
        oracle.addPre87LegacyScope(u2.getId(), "sys-a", u2PreLeg.getId());

        List<SeededAuthOracle.RevokedHandle> revokedHandles = new ArrayList<>();
        int mismatches = 0;

        for (int step = 1; step <= totalSteps; step++) {
            String opDesc;
            if (step == cutoverStep) {
                var base = accessMigrationService.captureBaseline(superPrincipal);
                accessMigrationService.expandLegacyPairs(superPrincipal, base.batchId());
                var diff = accessMigrationService.runShadowDiff(superPrincipal, base.batchId(), null, null);
                assertThat(diff.passed()).as("Cutover shadowDiff failed at step %d", step).isTrue();
                assertThat(diff.addedCount()).isZero();
                assertThat(diff.lostCount()).isZero();
                var cut = accessMigrationService.cutover(superPrincipal, base.batchId());
                assertThat(cut.status()).isEqualTo(ObsAccessMigration.STATUS_COMPLETED);
                oracle.completeMigration(base.batchId());
                opDesc = "cutover(" + base.batchId() + ")";
            } else {
                int choice = rng.nextInt(100);
                AuthUser target = users.get(rng.nextInt(users.size()));
                boolean isEnabled = oracle.isEnabled(target.getId());
                if (choice < 12) {
                    // Role permission/scope edit
                    AuthRole role = roleList.get(rng.nextInt(roleList.size()));
                    AuthRole freshRole = roleRepository.findById(role.getId()).orElseThrow();
                    Set<String> nextPerms = nonEmptyPermSets.get(rng.nextInt(nonEmptyPermSets.size()));
                    Set<String> nextSys = roleScopeChoices.get(rng.nextInt(roleScopeChoices.size()));
                    var preview = roleAccessService.previewAccess(superPrincipal, freshRole.getId(),
                            new RoleAccessPreviewRequest(List.copyOf(nextPerms), List.copyOf(nextSys),
                                    null, null, freshRole.getVersion()), null);
                    roleAccessService.commitAccess(superPrincipal, freshRole.getId(),
                            new RoleAccessCommitRequest(List.copyOf(nextPerms), List.copyOf(nextSys),
                                    null, null, preview.previewId(), freshRole.getVersion(),
                                    "r8-gen-role-" + step + "-" + UUID.randomUUID()), null);
                    oracle.editRole(freshRole.getId(), nextPerms, nextSys);
                    opDesc = "editRole(" + freshRole.getCode() + ", perms=" + nextPerms + ", sys=" + nextSys + ")";
                } else if (choice < 26) {
                    // User role replacement (1..2 roles, may drop last scoped role)
                    Set<Long> nextRoleIds = new LinkedHashSet<>();
                    int roleCount = 1 + rng.nextInt(2);
                    while (nextRoleIds.size() < roleCount) {
                        nextRoleIds.add(roleList.get(rng.nextInt(roleList.size())).getId());
                    }
                    AuthUser freshUser = userRepository.findById(target.getId()).orElseThrow();
                    List<String> nextCodes = nextRoleIds.stream().map(roleCodeById::get).toList();
                    userAdminService.replaceRoles(superPrincipal, target.getId(), nextCodes, freshUser.getVersion(), null);
                    oracle.replaceUserRoles(target.getId(), nextRoleIds);
                    opDesc = "replaceRoles(" + target.getUsername() + ", " + nextCodes + ")";
                } else if (choice < 48) {
                    // Paired USER_DIRECT grant (handles repeat idempotency & post-revoke new instance)
                    String sys = systems.get(rng.nextInt(systems.size()));
                    Set<String> heldPerms = oracle.permissionsOf(target.getId());
                    String perm = new ArrayList<>(heldPerms).get(rng.nextInt(heldPerms.size()));
                    String approval = "CHG-GEN-" + step;
                    boolean alreadyActive = oracle.hasActiveUserDirect(target.getId(), perm, sys);
                    userAccessService.grantUserScopePair(superPrincipal, target.getId(),
                            new UserScopePairRequest(perm, sys, approval), null);
                    String actualSrcId = userScopePairRepository
                            .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndStatus(
                                    target.getId(), sys, perm, ObsUserScopePair.SOURCE_USER_DIRECT,
                                    ObsUserScopePair.STATUS_ACTIVE)
                            .get(0).getSourceId();
                    if (alreadyActive) {
                        String prevId = oracle.activeUserDirectSourceId(target.getId(), perm, sys);
                        assertThat(actualSrcId).as("Active repeat USER_DIRECT must keep sourceId at step %d", step)
                                .isEqualTo(prevId);
                    } else {
                        assertThat(actualSrcId).matches(".*:i[0-9a-f]{8}$");
                        assertThat(revokedHandles.stream().map(SeededAuthOracle.RevokedHandle::sourceId))
                                .doesNotContain(actualSrcId);
                    }
                    oracle.recordUserDirectGrant(target.getId(), perm, sys, actualSrcId, approval);
                    opDesc = "grantUserDirect(" + target.getUsername() + ", " + perm + ", " + sys + ")";
                } else if (choice < 65) {
                    // Legacy API grant (LEGACY_API_DIRECT)
                    String sys = systems.get(rng.nextInt(systems.size()));
                    Map<String, String> prevActiveIds = oracle.activeLegacyApiSourceIds(target.getId(), sys);
                    systemScopeAdminService.grant(target.getId(), sys, BOOTSTRAP_USER);
                    Map<String, String> actualIds = new LinkedHashMap<>();
                    for (String perm : oracle.permissionsOf(target.getId())) {
                        String actualSrcId = userScopePairRepository
                                .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndStatus(
                                        target.getId(), sys, perm, ObsUserScopePair.SOURCE_LEGACY_API_DIRECT,
                                        ObsUserScopePair.STATUS_ACTIVE)
                                .get(0).getSourceId();
                        if (prevActiveIds.containsKey(perm)) {
                            assertThat(actualSrcId).isEqualTo(prevActiveIds.get(perm));
                        } else {
                            assertThat(actualSrcId).matches(".*:i[0-9a-f]{8}$");
                            assertThat(revokedHandles.stream().map(SeededAuthOracle.RevokedHandle::sourceId))
                                    .doesNotContain(actualSrcId);
                        }
                        actualIds.put(perm, actualSrcId);
                    }
                    oracle.recordLegacyApiGrant(target.getId(), sys, actualIds);
                    opDesc = "legacyGrant(" + target.getUsername() + ", " + sys + ")";
                } else if (choice < 74) {
                    // Legacy API revoke
                    String sys = systems.get(rng.nextInt(systems.size()));
                    List<SeededAuthOracle.RevokedHandle> willRevoke = oracle.activeLegacyHandles(target.getId(), sys);
                    systemScopeAdminService.revoke(target.getId(), sys, BOOTSTRAP_USER);
                    oracle.recordLegacyApiRevoke(target.getId(), sys);
                    revokedHandles.addAll(willRevoke);
                    opDesc = "legacyRevoke(" + target.getUsername() + ", " + sys + ")";
                } else if (choice < 86) {
                    // Exact single-instance revokeUserScopePair by (sourceKind, sourceId)
                    SeededAuthOracle.PairRow candidate = oracle.pickRandomActiveRevocable(target.getId(), rng);
                    if (candidate != null) {
                        userAccessService.revokeUserScopePair(superPrincipal, target.getId(),
                                candidate.perm, candidate.systemKey, candidate.sourceKind, candidate.sourceId, null);
                        oracle.recordPairRevoke(candidate);
                        revokedHandles.add(new SeededAuthOracle.RevokedHandle(
                                candidate.userId, candidate.perm, candidate.systemKey, candidate.sourceKind, candidate.sourceId));
                        opDesc = "revokePair(" + target.getUsername() + ", " + candidate.sourceKind + ", " + candidate.sourceId + ")";
                    } else {
                        opDesc = "noop-no-revocable";
                    }
                } else if (choice < 93) {
                    // Stale-revoke attempt with previously revoked sourceId -> MUST throw 404, zero harm!
                    if (!revokedHandles.isEmpty()) {
                        SeededAuthOracle.RevokedHandle stale = revokedHandles.get(rng.nextInt(revokedHandles.size()));
                        assertThatThrownBy(() -> userAccessService.revokeUserScopePair(superPrincipal, stale.userId,
                                stale.perm, stale.systemKey, stale.sourceKind, stale.sourceId, null))
                                .isInstanceOf(SecurityAdminException.class)
                                .satisfies(ex -> assertThat(((SecurityAdminException) ex).getHttpStatus()).isEqualTo(404));
                        opDesc = "staleRevoke404(" + stale.sourceId + ")";
                    } else {
                        opDesc = "noop-no-stale";
                    }
                } else {
                    // User disable & re-enable
                    AuthUser freshUser = userRepository.findById(target.getId()).orElseThrow();
                    boolean nextEnabled = !isEnabled;
                    userAdminService.updateUser(superPrincipal, target.getId(), null, nextEnabled, freshUser.getVersion(), null);
                    oracle.setUserEnabled(target.getId(), nextEnabled);
                    opDesc = "setEnabled(" + target.getUsername() + ", " + nextEnabled + ")";
                }
            }

            // On EVERY SINGLE STEP compare expected vs actual for ALL 3 users!
            for (AuthUser u : users) {
                AuthUser fresh = userRepository.findById(u.getId()).orElseThrow();
                UserEffectiveAccessResponse actualResp = userAccessService.getEffectiveAccess(superPrincipal, u.getId());
                Map<String, List<String>> expectedByPerm = oracle.expectedSystemsByPermission(u.getId());
                Set<String> expectedSourceSet = oracle.expectedActiveSourceKeys(u.getId());

                Set<String> actualSourceSet = actualResp.effectivePairs().stream()
                        .flatMap(entry -> entry.sources().stream()
                                .map(s -> entry.permissionCode() + "|" + entry.systemKey() + "|" + s.sourceKind() + "|" + s.sourceId()))
                        .collect(Collectors.toCollection(TreeSet::new));

                if (!expectedByPerm.equals(actualResp.systemsByPermission()) || !expectedSourceSet.equals(actualSourceSet)) {
                    mismatches++;
                }
                assertThat(actualResp.systemsByPermission())
                        .as("Step %d [%s] user=%s systemsByPermission mismatch", step, opDesc, u.getUsername())
                        .isEqualTo(expectedByPerm);
                assertThat(actualSourceSet)
                        .as("Step %d [%s] user=%s active (perm,sys,sourceKind,sourceId) mismatch", step, opDesc, u.getUsername())
                        .isEqualTo(expectedSourceSet);

                CurrentUserPrincipal p = CurrentUserPrincipal.from(fresh);
                for (String perm : perms) {
                    Set<String> expSys = new TreeSet<>(expectedByPerm.getOrDefault(perm, List.of()));
                    assertThat(systemScopeService.visibleSystemKeys(p, perm))
                            .as("Step %d [%s] user=%s visibleSystemKeys(%s)", step, opDesc, u.getUsername(), perm)
                            .isEqualTo(expSys);
                }
            }
        }
        LOG.info("R8_GEN_ORACLE seed={} steps={} mismatches={}", seed, totalSteps, mismatches);
        assertThat(mismatches).isZero();
    }

    // -------------------------------------------------------------------------
    // Test 3: Group Q / R / S Deep Variants, Duplicate-ID Upgrade & Stale Revoke Protection
    // -------------------------------------------------------------------------
    @Test
    void r8_groupQRS_deepVariantsDuplicateUpgradeAndStaleRevokeProtection() throws Exception {
        Set<String> bothPerms = Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ);
        AuthRole unscopedBoth = createCustomRole("R8_Q_UB_" + SEQ.incrementAndGet(), bothPerms, Set.of());
        AuthRole roleA = createCustomRole("R8_Q_A_" + SEQ.incrementAndGet(), bothPerms, Set.of("sys-a"));
        AuthRole roleB = createCustomRole("R8_Q_B_" + SEQ.incrementAndGet(), bothPerms, Set.of("sys-b"));
        AuthRole roleLogA = createCustomRole("R8_Q_LA_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-a"));
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);

        // --- Q(a): Migrate A only -> A & B both remain -> remove role A -> A stays gone, B still active! ---
        AuthUser uQa = createUser("r8-qa-" + SEQ.incrementAndGet(), Set.of(unscopedBoth));
        legacyGrantRow(uQa.getId(), "sys-a");
        legacyGrantRow(uQa.getId(), "sys-b");
        userAccessService.migrateLegacyToRole(superPrincipal, uQa.getId(),
                new UserLegacyMigrateToRoleRequest(roleA.getCode(), List.of("sys-a"),
                        userRepository.findById(uQa.getId()).orElseThrow().getVersion()), null);
        CurrentUserPrincipal pQa = CurrentUserPrincipal.from(userRepository.findById(uQa.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pQa, PermissionCodes.OBS_LOG_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");
        userAdminService.replaceRoles(superPrincipal, uQa.getId(), List.of(unscopedBoth.getCode()),
                userRepository.findById(uQa.getId()).orElseThrow().getVersion(), null);
        pQa = CurrentUserPrincipal.from(userRepository.findById(uQa.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pQa, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");
        assertThat(systemScopeService.visibleSystemKeys(pQa, PermissionCodes.OBS_METRICS_READ)).containsExactly("sys-b");

        // --- Q(b): Reverse: migrate B only -> A preserved! ---
        AuthUser uQb = createUser("r8-qb-" + SEQ.incrementAndGet(), Set.of(unscopedBoth));
        legacyGrantRow(uQb.getId(), "sys-a");
        legacyGrantRow(uQb.getId(), "sys-b");
        userAccessService.migrateLegacyToRole(superPrincipal, uQb.getId(),
                new UserLegacyMigrateToRoleRequest(roleB.getCode(), List.of("sys-b"),
                        userRepository.findById(uQb.getId()).orElseThrow().getVersion()), null);
        CurrentUserPrincipal pQb = CurrentUserPrincipal.from(userRepository.findById(uQb.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pQb, PermissionCodes.OBS_LOG_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");
        assertThat(systemScopeService.visibleSystemKeys(pQb, PermissionCodes.OBS_METRICS_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");

        // --- Q(c): Partial permission on same system: migrate role(LOG -> A) -> LOG=[A,B], METRICS=[A,B]; remove role -> LOG=[B], METRICS=[A,B]! ---
        AuthUser uQc = createUser("r8-qc-" + SEQ.incrementAndGet(), Set.of(unscopedBoth));
        legacyGrantRow(uQc.getId(), "sys-a");
        legacyGrantRow(uQc.getId(), "sys-b");
        userAccessService.migrateLegacyToRole(superPrincipal, uQc.getId(),
                new UserLegacyMigrateToRoleRequest(roleLogA.getCode(), List.of("sys-a"),
                        userRepository.findById(uQc.getId()).orElseThrow().getVersion()), null);
        CurrentUserPrincipal pQc = CurrentUserPrincipal.from(userRepository.findById(uQc.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pQc, PermissionCodes.OBS_LOG_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");
        assertThat(systemScopeService.visibleSystemKeys(pQc, PermissionCodes.OBS_METRICS_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");
        userAdminService.replaceRoles(superPrincipal, uQc.getId(), List.of(unscopedBoth.getCode()),
                userRepository.findById(uQc.getId()).orElseThrow().getVersion(), null);
        pQc = CurrentUserPrincipal.from(userRepository.findById(uQc.getId()).orElseThrow());
        assertThat(systemScopeService.visibleSystemKeys(pQc, PermissionCodes.OBS_LOG_READ)).containsExactly("sys-b");
        assertThat(systemScopeService.visibleSystemKeys(pQc, PermissionCodes.OBS_METRICS_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");

        // --- Q(d): Scoped A-admin migrates A while B stays untouched & invisible! ---
        AuthRole adminARole = createCustomRole("R8_Q_ADMA_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE,
                        PermissionCodes.OBS_USER_READ, PermissionCodes.OBS_USER_WRITE,
                        PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ),
                Set.of("sys-a"));
        AuthUser adminA = createUser("r8-q-adma-" + SEQ.incrementAndGet(), Set.of(adminARole));
        CurrentUserPrincipal adminAPrincipal = CurrentUserPrincipal.from(adminA);
        AuthUser uQd = createUser("r8-qd-" + SEQ.incrementAndGet(), Set.of(unscopedBoth));
        legacyGrantRow(uQd.getId(), "sys-a");
        legacyGrantRow(uQd.getId(), "sys-b");
        UserEffectiveAccessResponse adminAView = userAccessService.migrateLegacyToRole(adminAPrincipal, uQd.getId(),
                new UserLegacyMigrateToRoleRequest(roleA.getCode(), List.of("sys-a"),
                        userRepository.findById(uQd.getId()).orElseThrow().getVersion()), null);
        assertThat(adminAView.systemsByPermission().get(PermissionCodes.OBS_LOG_READ)).containsExactly("sys-a");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(uQd.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");

        // --- Q(e): Dormant legacy sys-c (user already had scoped role) is NEVER woken up during migrateLegacyToRole! ---
        AuthUser uQe = createUser("r8-qe-" + SEQ.incrementAndGet(), Set.of(roleB));
        legacyGrantRow(uQe.getId(), "sys-c");
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(uQe), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-b");
        userAccessService.migrateLegacyToRole(superPrincipal, uQe.getId(),
                new UserLegacyMigrateToRoleRequest(roleA.getCode(), List.of("sys-a"),
                        userRepository.findById(uQe.getId()).orElseThrow().getVersion()), null);
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(userRepository.findById(uQe.getId()).orElseThrow()),
                PermissionCodes.OBS_LOG_READ)).containsExactlyInAnyOrder("sys-a", "sys-b");

        // --- R(a): Two roles sharing 1 legacy row via SystemScopeAdminService.grant crystallization ---
        AuthRole compatR1 = createCustomRole("R8_R_C1_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole compatR2 = createCustomRole("R8_R_C2_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser uRa = createUser("r8-ra-" + SEQ.incrementAndGet(), Set.of(compatR1, compatR2));
        legacyGrantRow(uRa.getId(), "sys-a");
        systemScopeAdminService.grant(uRa.getId(), "sys-a", BOOTSTRAP_USER);
        List<AccessSourceDto> raCompat = sourcesForPair(uRa.getId(), PermissionCodes.OBS_LOG_READ, "sys-a").stream()
                .filter(s -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(s.sourceKind()))
                .toList();
        assertThat(raCompat).hasSize(2);
        assertThat(raCompat.stream().map(AccessSourceDto::sourceId).distinct()).hasSize(2);
        assertThat(raCompat.stream().map(AccessSourceDto::sourceId))
                .allMatch(id -> id.startsWith("hist-legacy:") && id.contains(":r") && id.endsWith(":" + PermissionCodes.OBS_LOG_READ));
        // Revoke first keeps second; revoke last clears LEGACY_COMPAT!
        userAccessService.revokeUserScopePair(superPrincipal, uRa.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_COMPAT, raCompat.get(0).sourceId(), null);
        assertThat(sourcesForPair(uRa.getId(), PermissionCodes.OBS_LOG_READ, "sys-a").stream()
                .filter(s -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(s.sourceKind()))
                .map(AccessSourceDto::sourceId)).containsExactly(raCompat.get(1).sourceId());
        userAccessService.revokeUserScopePair(superPrincipal, uRa.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_COMPAT, raCompat.get(1).sourceId(), null);
        assertThat(sourcesForPair(uRa.getId(), PermissionCodes.OBS_LOG_READ, "sys-a").stream()
                .filter(s -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(s.sourceKind()))).isEmpty();

        // --- R(b): Pre-Round-8 duplicate sourceId upgrade (idempotent!) ---
        AuthUser uRb = createUser("r8-rb-" + SEQ.incrementAndGet(), Set.of(compatR1, compatR2));
        legacyGrantRow(uRb.getId(), "sys-a");
        Instant now = Instant.now();
        ObsUserScopePair dup1 = userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uRb.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT).sourceId("mig:old-r6:legacy:99")
                .sourceRoleId(compatR1.getId()).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("old-mig").createdAt(now).build());
        ObsUserScopePair dup2 = userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uRb.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT).sourceId("mig:old-r6:legacy:99")
                .sourceRoleId(compatR2.getId()).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("old-mig").createdAt(now).build());

        assertThat(accessMigrationService.upgradeDuplicateSourceIds()).isEqualTo(2);
        assertThat(accessMigrationService.upgradeDuplicateSourceIds()).isZero();
        String upId1 = userScopePairRepository.findById(dup1.getId()).orElseThrow().getSourceId();
        String upId2 = userScopePairRepository.findById(dup2.getId()).orElseThrow().getSourceId();
        assertThat(upId1).isNotEqualTo(upId2);
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(uRb), PermissionCodes.OBS_LOG_READ))
                .containsExactly("sys-a");

        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uRb.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_LEGACY_COMPAT)
                        .param("sourceId", upId1))
                .andExpect(status().isOk());
        assertThat(sourcesForPair(uRb.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceId).containsExactly(upId2);
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uRb.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_LEGACY_COMPAT)
                        .param("sourceId", upId2))
                .andExpect(status().isOk());
        assertThat(systemScopeService.visibleSystemKeys(CurrentUserPrincipal.from(uRb), PermissionCodes.OBS_LOG_READ)).isEmpty();

        // --- R(c): Stale revoke protection on instance-versioned USER_DIRECT ---
        AuthUser uRc = createUser("r8-rc-" + SEQ.incrementAndGet(), Set.of(compatR1));
        userAccessService.grantUserScopePair(superPrincipal, uRc.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-1"), null);
        String sourceId1 = sourcesForPair(uRc.getId(), PermissionCodes.OBS_LOG_READ, "sys-a").get(0).sourceId();
        assertThat(sourceId1).matches(".*:i[0-9a-f]{8}$");

        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uRc.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_USER_DIRECT)
                        .param("sourceId", sourceId1))
                .andExpect(status().isOk());

        userAccessService.grantUserScopePair(superPrincipal, uRc.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-2"), null);
        String sourceId2 = sourcesForPair(uRc.getId(), PermissionCodes.OBS_LOG_READ, "sys-a").get(0).sourceId();
        assertThat(sourceId2).isNotEqualTo(sourceId1).matches(".*:i[0-9a-f]{8}$");

        // Repeat grant on ACTIVE USER_DIRECT -> idempotent (same sourceId2, count=1)!
        userAccessService.grantUserScopePair(superPrincipal, uRc.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-2-UPD"), null);
        List<AccessSourceDto> afterRepeat = sourcesForPair(uRc.getId(), PermissionCodes.OBS_LOG_READ, "sys-a");
        assertThat(afterRepeat).hasSize(1);
        assertThat(afterRepeat.get(0).sourceId()).isEqualTo(sourceId2);

        // Stale revoke with sourceId1 -> HTTP 404, sourceId2 remains ACTIVE!
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uRc.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceKind", ObsUserScopePair.SOURCE_USER_DIRECT)
                        .param("sourceId", sourceId1))
                .andExpect(status().isNotFound());
        assertThat(sourcesForPair(uRc.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceId).containsExactly(sourceId2);

        // --- S deep variants ---
        AuthUser uS = createUser("r8-s-" + SEQ.incrementAndGet(), Set.of(compatR1));
        userAccessService.grantUserScopePair(superPrincipal, uS.getId(),
                new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-b", "CHG-SB"), null);
        String sbDirectId = sourcesForPair(uS.getId(), PermissionCodes.OBS_LOG_READ, "sys-b").get(0).sourceId();
        systemScopeAdminService.grant(uS.getId(), "sys-b", BOOTSTRAP_USER);

        // Unauthorized A-admin calling DELETE with sourceKind=BOGUS on sys-b -> HTTP 403 BEFORE 400!
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uS.getId())
                        .session(login(adminA.getUsername(), TEST_PASS)).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-b")
                        .param("sourceKind", "BOGUS"))
                .andExpect(status().isForbidden());

        // Multi-source with sourceId + omitted / "" / "   " sourceKind -> ALL 409 SCOPE_SOURCE_AMBIGUOUS!
        long revBefore = accessRevisionService.currentAccessRevision();
        long authVerBefore = userRepository.findById(uS.getId()).orElseThrow().getAuthVersion();
        for (String kindParam : new String[]{null, "", "   "}) {
            var req = delete("/api/v1/security/users/{id}/scope-pairs", uS.getId()).session(sup).with(csrf())
                    .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                    .param("systemKey", "sys-b")
                    .param("sourceId", sbDirectId);
            if (kindParam != null) {
                req.param("sourceKind", kindParam);
            }
            String body = mockMvc.perform(req)
                    .andExpect(status().isConflict())
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).contains("SCOPE_SOURCE_AMBIGUOUS");
        }
        assertThat(accessRevisionService.currentAccessRevision()).isEqualTo(revBefore);
        assertThat(userRepository.findById(uS.getId()).orElseThrow().getAuthVersion()).isEqualTo(authVerBefore);

        // Single source with wrong/stale sourceId -> HTTP 404 (never falls back to deleting active instance!)
        mockMvc.perform(delete("/api/v1/security/users/{id}/scope-pairs", uRc.getId()).session(sup).with(csrf())
                        .param("permissionCode", PermissionCodes.OBS_LOG_READ)
                        .param("systemKey", "sys-a")
                        .param("sourceId", "direct:wrong:stale:i00000000"))
                .andExpect(status().isNotFound());
        assertThat(sourcesForPair(uRc.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceId).containsExactly(sourceId2);
    }

    // -------------------------------------------------------------------------
    // Test 4: Group T — Persistent Adjudication Lifecycle & Round 5/6/7 Upgrade Samples
    // -------------------------------------------------------------------------
    @Test
    void r8_groupT_persistentAdjudicationLifecycleAndRound567UpgradeSamples() throws Exception {
        Set<String> bothPerms = Set.of(PermissionCodes.OBS_LOG_READ, PermissionCodes.OBS_METRICS_READ);
        AuthRole logRole = createCustomRole("R8_T_L_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole bothRole = createCustomRole("R8_T_B_" + SEQ.incrementAndGet(), bothPerms, Set.of());
        AuthRole readerRole = createCustomRole("R8_T_R_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_ROLE_READ, PermissionCodes.OBS_ROLE_WRITE, PermissionCodes.OBS_LOG_READ),
                Set.of("sys-a"));

        AuthUser nonSuper = createUser("r8-t-ns-" + SEQ.incrementAndGet(), Set.of(readerRole));
        Instant now = Instant.now();

        // Round 5 sample 1: provably legacy-api-origin USER_DIRECT
        AuthUser uR5Leg = createUser("r8-t-r5l-" + SEQ.incrementAndGet(), Set.of(logRole));
        ObsUserScopePair pConfirmNative = userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uR5Leg.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_USER_DIRECT)
                .sourceId("direct:" + uR5Leg.getId() + ":OBS_LOG_READ:sys-a")
                .sourceRoleId(0L).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("admin").approvalRef("legacy-compat-api").createdAt(now).build());
        legacyGrantRow(uR5Leg.getId(), "sys-a");
        auditService.record(superPrincipal, "SYSTEM_SCOPE_GRANT", "USER_SYSTEM_SCOPE",
                String.valueOf(uR5Leg.getId()), "SUCCESS", Map.of("systemKey", "sys-a"), null);

        // Round 5 sample 2: ambiguous mixed USER_DIRECT (both audits)
        AuthUser uR5Amb = createUser("r8-t-r5a-" + SEQ.incrementAndGet(), Set.of(logRole));
        ObsUserScopePair pReclassify = userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uR5Amb.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_USER_DIRECT)
                .sourceId("direct:" + uR5Amb.getId() + ":OBS_LOG_READ:sys-a")
                .sourceRoleId(0L).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("admin").approvalRef("legacy-compat-api").createdAt(now).build());
        legacyGrantRow(uR5Amb.getId(), "sys-a");
        auditService.record(superPrincipal, "SYSTEM_SCOPE_GRANT", "USER_SYSTEM_SCOPE",
                String.valueOf(uR5Amb.getId()), "SUCCESS", Map.of("systemKey", "sys-a"), null);
        auditService.record(superPrincipal, "USER_SCOPE_PAIR_GRANTED", "AUTH_USER",
                String.valueOf(uR5Amb.getId()), "SUCCESS",
                Map.of("targetUserId", uR5Amb.getId(), "permissionCode", PermissionCodes.OBS_LOG_READ, "systemKey", "sys-a"), null);

        // Round 5 sample 3: mixed USER_DIRECT to exercise RETIRE_PAIR
        AuthUser uR5Ret = createUser("r8-t-r5r-" + SEQ.incrementAndGet(), Set.of(logRole));
        ObsUserScopePair pRetire = userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uR5Ret.getId()).systemKey("sys-a").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_USER_DIRECT)
                .sourceId("direct:" + uR5Ret.getId() + ":OBS_LOG_READ:sys-a")
                .sourceRoleId(0L).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("admin").approvalRef("legacy-compat-api").createdAt(now).build());
        legacyGrantRow(uR5Ret.getId(), "sys-a");
        auditService.record(superPrincipal, "SYSTEM_SCOPE_GRANT", "USER_SYSTEM_SCOPE",
                String.valueOf(uR5Ret.getId()), "SUCCESS", Map.of("systemKey", "sys-a"), null);

        // Round 6 sample: duplicate-sourceId LEGACY_COMPAT rows across 2 roles
        AuthRole dupRole1 = createCustomRole("R8_T_D1_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole dupRole2 = createCustomRole("R8_T_D2_" + SEQ.incrementAndGet(), Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthUser uR6 = createUser("r8-t-r6-" + SEQ.incrementAndGet(), Set.of(dupRole1, dupRole2));
        legacyGrantRow(uR6.getId(), "sys-b");
        userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uR6.getId()).systemKey("sys-b").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT).sourceId("mig:old-t:legacy:66")
                .sourceRoleId(dupRole1.getId()).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("old-mig").createdAt(now).build());
        userScopePairRepository.saveAndFlush(ObsUserScopePair.builder()
                .userId(uR6.getId()).systemKey("sys-b").permissionCode(PermissionCodes.OBS_LOG_READ)
                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT).sourceId("mig:old-t:legacy:66")
                .sourceRoleId(dupRole2.getId()).status(ObsUserScopePair.STATUS_ACTIVE)
                .grantedBy("old-mig").createdAt(now).build());

        // Round 7 sample: LEGACY_API_DIRECT partial revoke (LOG revoked, METRICS active)
        AuthUser uR7 = createUser("r8-t-r7-" + SEQ.incrementAndGet(), Set.of(bothRole));
        MockHttpSession sup = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("userId", uR7.getId(), "systemKey", "sys-a"))))
                .andExpect(status().isOk());
        userAccessService.revokeUserScopePair(superPrincipal, uR7.getId(),
                PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, null, null);

        // Scan -> OPEN adjudications persisted & cutoverBlocked=true!
        var report = accessMigrationService.auditHistoricalMixedDirectRecords(superPrincipal);
        assertThat(report.cutoverBlocked()).isTrue();
        assertThat(adjudicationRepository.findByStatusOrderByIdAsc(ObsAccessHistoricalAdjudication.STATUS_OPEN))
                .hasSize(3);

        // Fresh grant/revoke + unrelated permission audit + re-scan -> cutoverBlocked STAYS true!
        mockMvc.perform(post("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("userId", uR5Leg.getId(), "systemKey", "sys-b"))))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/admin/system-scope").session(sup).with(csrf())
                        .param("userId", String.valueOf(uR5Leg.getId()))
                        .param("systemKey", "sys-b"))
                .andExpect(status().isOk());
        auditService.record(superPrincipal, "USER_SCOPE_PAIR_GRANTED", "AUTH_USER",
                String.valueOf(uR5Leg.getId()), "SUCCESS",
                Map.of("targetUserId", uR5Leg.getId(), "permissionCode", PermissionCodes.OBS_METRICS_READ, "systemKey", "sys-c"), null);
        assertThat(accessMigrationService.auditHistoricalMixedDirectRecords(superPrincipal).cutoverBlocked()).isTrue();

        // HTTP POST /shadow-diff returns 409 HISTORICAL_MIXED_DIRECT_REVIEW_REQUIRED with zero state change!
        var baseline = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId());
        String shadowBlocked = mockMvc.perform(post("/api/v1/security/access-migration/{batchId}/shadow-diff", baseline.batchId())
                        .session(sup).with(csrf()))
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();
        assertThat(shadowBlocked).contains("HISTORICAL_MIXED_DIRECT_REVIEW_REQUIRED");
        assertThat(accessMigrationRepository.findById(baseline.batchId()).orElseThrow().getStatus())
                .isEqualTo(ObsAccessMigration.STATUS_EXPANDED);

        // Simulate a batch already in SHADOW_PASSED to prove HTTP POST /cutover also enforces the gate (409)!
        ObsAccessMigration batchEntity = accessMigrationRepository.findById(baseline.batchId()).orElseThrow();
        batchEntity.setStatus(ObsAccessMigration.STATUS_SHADOW_PASSED);
        batchEntity.setAddedCount(0);
        batchEntity.setLostCount(0);
        accessMigrationRepository.saveAndFlush(batchEntity);
        String cutoverBlocked = mockMvc.perform(post("/api/v1/security/access-migration/{batchId}/cutover", baseline.batchId())
                        .session(sup).with(csrf()))
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();
        assertThat(cutoverBlocked).contains("HISTORICAL_MIXED_DIRECT_REVIEW_REQUIRED");
        assertThat(accessMigrationRepository.findById(baseline.batchId()).orElseThrow().getStatus())
                .isEqualTo(ObsAccessMigration.STATUS_SHADOW_PASSED);

        // Non-SUPER_ADMIN calling resolve endpoint -> HTTP 403!
        ObsAccessHistoricalAdjudication adj1 = adjudicationRepository.findByPairId(pConfirmNative.getId()).orElseThrow();
        mockMvc.perform(post("/api/v1/security/access-migration/historical-direct-audit/{pairId}/resolve", pConfirmNative.getId())
                        .session(login(nonSuper.getUsername(), TEST_PASS)).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new HistoricalAdjudicationResolveRequest(
                                ObsAccessHistoricalAdjudication.DECISION_CONFIRM_NATIVE_DIRECT,
                                "attempt", adj1.getVersion()))))
                .andExpect(status().isForbidden());

        // Wrong expectedVersion -> HTTP 409!
        mockMvc.perform(post("/api/v1/security/access-migration/historical-direct-audit/{pairId}/resolve", pConfirmNative.getId())
                        .session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new HistoricalAdjudicationResolveRequest(
                                ObsAccessHistoricalAdjudication.DECISION_CONFIRM_NATIVE_DIRECT,
                                "bad version", adj1.getVersion() + 99))))
                .andExpect(status().isConflict());

        // Exercise ALL 3 controlled resolution decisions!
        // 1. CONFIRM_NATIVE_DIRECT
        mockMvc.perform(post("/api/v1/security/access-migration/historical-direct-audit/{pairId}/resolve", pConfirmNative.getId())
                        .session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new HistoricalAdjudicationResolveRequest(
                                ObsAccessHistoricalAdjudication.DECISION_CONFIRM_NATIVE_DIRECT,
                                "Ticket CHG-801 verified native", adj1.getVersion()))))
                .andExpect(status().isOk());
        assertThat(adjudicationRepository.findByPairId(pConfirmNative.getId()).orElseThrow().getStatus())
                .isEqualTo(ObsAccessHistoricalAdjudication.STATUS_RESOLVED_NATIVE_DIRECT);

        // 2. RECLASSIFY_TO_LEGACY_API_DIRECT
        ObsAccessHistoricalAdjudication adj2 = adjudicationRepository.findByPairId(pReclassify.getId()).orElseThrow();
        mockMvc.perform(post("/api/v1/security/access-migration/historical-direct-audit/{pairId}/resolve", pReclassify.getId())
                        .session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new HistoricalAdjudicationResolveRequest(
                                ObsAccessHistoricalAdjudication.DECISION_RECLASSIFY_TO_LEGACY_API_DIRECT,
                                "Ticket CHG-802 confirmed legacy origin", adj2.getVersion()))))
                .andExpect(status().isOk());
        assertThat(adjudicationRepository.findByPairId(pReclassify.getId()).orElseThrow().getStatus())
                .isEqualTo(ObsAccessHistoricalAdjudication.STATUS_RESOLVED_RECLASSIFIED_LEGACY_API);
        assertThat(sourcesForPair(uR5Amb.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceKind)
                .containsExactly(ObsUserScopePair.SOURCE_LEGACY_API_DIRECT);

        // 3. RETIRE_PAIR
        ObsAccessHistoricalAdjudication adj3 = adjudicationRepository.findByPairId(pRetire.getId()).orElseThrow();
        mockMvc.perform(post("/api/v1/security/access-migration/historical-direct-audit/{pairId}/resolve", pRetire.getId())
                        .session(sup).with(csrf())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(new HistoricalAdjudicationResolveRequest(
                                ObsAccessHistoricalAdjudication.DECISION_RETIRE_PAIR,
                                "Ticket CHG-803 retired stale pair", adj3.getVersion()))))
                .andExpect(status().isOk());
        assertThat(adjudicationRepository.findByPairId(pRetire.getId()).orElseThrow().getStatus())
                .isEqualTo(ObsAccessHistoricalAdjudication.STATUS_RESOLVED_RETIRED);
        assertThat(userScopePairRepository.findById(pRetire.getId()).orElseThrow().getStatus())
                .isEqualTo(ObsUserScopePair.STATUS_REVOKED);
        assertThat(sourcesForPair(uR5Ret.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceKind)
                .doesNotContain(ObsUserScopePair.SOURCE_USER_DIRECT);

        // Verify 3 HISTORICAL_DIRECT_ADJUDICATED audit events persisted!
        assertThat(auditRepository.findAll().stream()
                .filter(e -> "HISTORICAL_DIRECT_ADJUDICATED".equals(e.getAction()))
                .count()).isEqualTo(3);

        // cutoverBlocked is now false -> upgradeDuplicateSourceIds + full migration completes with added=0, lost=0!
        assertThat(accessMigrationService.auditHistoricalMixedDirectRecords(superPrincipal).cutoverBlocked()).isFalse();
        accessMigrationService.upgradeDuplicateSourceIds();
        var freshBase = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, freshBase.batchId());
        var cleanDiff = accessMigrationService.runShadowDiff(superPrincipal, freshBase.batchId(), null, null);
        assertThat(cleanDiff.passed()).isTrue();
        assertThat(cleanDiff.addedCount()).isZero();
        assertThat(cleanDiff.lostCount()).isZero();
        var cutover = accessMigrationService.cutover(superPrincipal, freshBase.batchId());
        assertThat(cutover.status()).isEqualTo(ObsAccessMigration.STATUS_COMPLETED);
    }

    // -------------------------------------------------------------------------
    // Test 5: Real Multi-Thread Business Transaction Concurrency
    // -------------------------------------------------------------------------
    @Test
    void r8_realMultiThreadBusinessTransactionConcurrency() throws Exception {
        AuthRole logRole = createCustomRole("R8_C_LOG_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole scopedB = createCustomRole("R8_C_SB_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_LOG_READ), Set.of("sys-b"));

        // (a) Concurrent USER_DIRECT grant + LEGACY_API_DIRECT grant on same (user, perm, sys)
        AuthUser uA = createUser("r8-ca-" + SEQ.incrementAndGet(), Set.of(logRole));
        ExecutorService poolA = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch readyA = new CountDownLatch(2);
            CountDownLatch goA = new CountDownLatch(1);
            Future<?> f1 = poolA.submit(() -> {
                awaitStart(readyA, goA);
                userAccessService.grantUserScopePair(superPrincipal, uA.getId(),
                        new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-CONC"), null);
            });
            Future<?> f2 = poolA.submit(() -> {
                awaitStart(readyA, goA);
                systemScopeAdminService.grant(uA.getId(), "sys-a", BOOTSTRAP_USER);
            });
            assertThat(readyA.await(5, TimeUnit.SECONDS)).isTrue();
            goA.countDown();
            f1.get(30, TimeUnit.SECONDS);
            f2.get(30, TimeUnit.SECONDS);
        } finally {
            poolA.shutdownNow();
        }
        assertThat(sourcesForPair(uA.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceKind)
                .containsExactlyInAnyOrder(ObsUserScopePair.SOURCE_USER_DIRECT, ObsUserScopePair.SOURCE_LEGACY_API_DIRECT);

        // (c) Role edit previewAccess followed by concurrent member role assignment before commitAccess -> 409 PREVIEW_STALE_MEMBERS
        AuthUser uNewMember = createUser("r8-cc-" + SEQ.incrementAndGet(), Set.of(logRole));
        AuthRole freshScopedB = roleRepository.findById(scopedB.getId()).orElseThrow();
        var preview = roleAccessService.previewAccess(superPrincipal, freshScopedB.getId(),
                new RoleAccessPreviewRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-b", "sys-c"),
                        null, null, freshScopedB.getVersion()), null);
        ExecutorService poolC = Executors.newSingleThreadExecutor();
        try {
            poolC.submit(() -> {
                AuthUser uFresh = userRepository.findById(uNewMember.getId()).orElseThrow();
                userAdminService.replaceRoles(superPrincipal, uFresh.getId(),
                        List.of(logRole.getCode(), scopedB.getCode()), uFresh.getVersion(), null);
            }).get(30, TimeUnit.SECONDS);
        } finally {
            poolC.shutdownNow();
        }
        assertThatThrownBy(() -> roleAccessService.commitAccess(superPrincipal, freshScopedB.getId(),
                new RoleAccessCommitRequest(List.of(PermissionCodes.OBS_LOG_READ), List.of("sys-b", "sys-c"),
                        null, null, preview.previewId(), freshScopedB.getVersion(), "r8-cc-" + UUID.randomUUID()), null))
                .isInstanceOf(SecurityAdminException.class)
                .satisfies(ex -> {
                    SecurityAdminException sae = (SecurityAdminException) ex;
                    assertThat(sae.getHttpStatus()).isEqualTo(409);
                    assertThat(sae.getMessage()).isEqualTo("PREVIEW_STALE_MEMBERS");
                });

        // (d) Migration captureBaseline -> expand -> shadowDiff followed by concurrent online grantUserScopePair before cutover
        //     -> cutover detects watermark drift and throws 409 MIGRATION_WATERMARK_DRIFTED, zero partial cutover!
        AuthUser uMig = createUser("r8-cd-" + SEQ.incrementAndGet(), Set.of(logRole));
        legacyGrantRow(uMig.getId(), "sys-c");
        var base = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, base.batchId());
        var diff = accessMigrationService.runShadowDiff(superPrincipal, base.batchId(), null, null);
        assertThat(diff.passed()).isTrue();
        ExecutorService poolD = Executors.newSingleThreadExecutor();
        try {
            poolD.submit(() -> userAccessService.grantUserScopePair(superPrincipal, uMig.getId(),
                    new UserScopePairRequest(PermissionCodes.OBS_LOG_READ, "sys-a", "CHG-DRIFT"), null))
                    .get(30, TimeUnit.SECONDS);
        } finally {
            poolD.shutdownNow();
        }
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, base.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .satisfies(ex -> {
                    SecurityAdminException sae = (SecurityAdminException) ex;
                    assertThat(sae.getHttpStatus()).isEqualTo(409);
                    assertThat(sae.getMessage()).isEqualTo("MIGRATION_WATERMARK_DRIFTED");
                });
        assertThat(accessMigrationRepository.findById(base.batchId()).orElseThrow().getStatus())
                .isEqualTo(ObsAccessMigration.STATUS_SHADOW_PASSED);
        assertThat(userScopePairRepository.findByStatusAndSourceIdStartingWith(
                ObsUserScopePair.STATUS_STAGED, PairedAccessService.migrationSourcePrefix(base.batchId())))
                .isNotEmpty();
        assertThat(accessMigrationRepository.existsByStatus(ObsAccessMigration.STATUS_COMPLETED)).isFalse();

        // (b) Two threads concurrently revoking the EXACT same sourceId -> 1 succeeds, 1 throws 404 SCOPE_PAIR_NOT_FOUND
        String directSrcId = sourcesForPair(uA.getId(), PermissionCodes.OBS_LOG_READ, "sys-a").stream()
                .filter(s -> ObsUserScopePair.SOURCE_USER_DIRECT.equals(s.sourceKind()))
                .findFirst().orElseThrow().sourceId();
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger notFoundCount = new AtomicInteger();
        ExecutorService poolB = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch readyB = new CountDownLatch(2);
            CountDownLatch goB = new CountDownLatch(1);
            Runnable revoker = () -> {
                awaitStart(readyB, goB);
                try {
                    userAccessService.revokeUserScopePair(superPrincipal, uA.getId(),
                            PermissionCodes.OBS_LOG_READ, "sys-a", ObsUserScopePair.SOURCE_USER_DIRECT, directSrcId, null);
                    okCount.incrementAndGet();
                } catch (SecurityAdminException ex) {
                    if (ex.getHttpStatus() == 404 && "SCOPE_PAIR_NOT_FOUND".equals(ex.getMessage())) {
                        notFoundCount.incrementAndGet();
                    } else {
                        throw ex;
                    }
                }
            };
            Future<?> r1 = poolB.submit(revoker);
            Future<?> r2 = poolB.submit(revoker);
            assertThat(readyB.await(5, TimeUnit.SECONDS)).isTrue();
            goB.countDown();
            r1.get(30, TimeUnit.SECONDS);
            r2.get(30, TimeUnit.SECONDS);
        } finally {
            poolB.shutdownNow();
        }
        assertThat(okCount.get()).isEqualTo(1);
        assertThat(notFoundCount.get()).isEqualTo(1);
        assertThat(sourcesForPair(uA.getId(), PermissionCodes.OBS_LOG_READ, "sys-a"))
                .extracting(AccessSourceDto::sourceKind)
                .containsExactly(ObsUserScopePair.SOURCE_LEGACY_API_DIRECT);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------
    private void awaitStart(CountDownLatch ready, CountDownLatch go) {
        ready.countDown();
        try {
            if (!go.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Start latch timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ex);
        }
    }

    private void completeCutoverCleanly() {
        var base = accessMigrationService.captureBaseline(superPrincipal);
        accessMigrationService.expandLegacyPairs(superPrincipal, base.batchId());
        var diff = accessMigrationService.runShadowDiff(superPrincipal, base.batchId(), null, null);
        assertThat(diff.passed()).isTrue();
        assertThat(diff.addedCount()).isZero();
        assertThat(diff.lostCount()).isZero();
        var cut = accessMigrationService.cutover(superPrincipal, base.batchId());
        assertThat(cut.status()).isEqualTo(ObsAccessMigration.STATUS_COMPLETED);
    }

    private List<String> rawLegacyTableSnapshot() {
        return jdbcTemplate.queryForList(
                "SELECT user_id, system_key FROM obs_user_system_scope ORDER BY user_id ASC, system_key ASC")
                .stream()
                .map(row -> row.get("user_id") + ":" + row.get("system_key"))
                .toList();
    }

    private List<AccessSourceDto> sourcesForPair(Long userId, String permissionCode, String systemKey) {
        return userAccessService.getEffectiveAccess(superPrincipal, userId).effectivePairs().stream()
                .filter(e -> permissionCode.equals(e.permissionCode()) && systemKey.equals(e.systemKey()))
                .flatMap(e -> e.sources().stream())
                .toList();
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
                            + "VALUES ('session-identity-v1', 'r8-ready', 'COMPLETED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        } else {
            jdbcTemplate.update(
                    "UPDATE obs_migration_state SET state = 'COMPLETED' WHERE migration_key = 'session-identity-v1'");
        }
    }

    private AuthRole createCustomRole(String code, Set<String> permCodes, Set<String> systemKeys) {
        RoleResponse created = roleAdminService.createRole(superPrincipal,
                new RoleCreateRequest(code, code, "R8 test role", List.copyOf(permCodes), List.copyOf(systemKeys)), null);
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

    private static Path locateMainJavaRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        Path fromBackend = cwd.resolve("src/main/java/com/observability");
        if (Files.isDirectory(fromBackend)) {
            return fromBackend;
        }
        Path fromRepo = cwd.resolve("observability/backend/src/main/java/com/observability");
        if (Files.isDirectory(fromRepo)) {
            return fromRepo;
        }
        throw new IllegalStateException("Cannot locate src/main/java/com/observability from " + cwd);
    }

    private static String stripJavaComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int i = 0;
        int n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '"' && (i == 0 || src.charAt(i - 1) != '\\')) {
                out.append(c);
                i++;
                while (i < n) {
                    char sc = src.charAt(i);
                    out.append(sc);
                    if (sc == '\\' && i + 1 < n) {
                        out.append(src.charAt(i + 1));
                        i += 2;
                        continue;
                    }
                    i++;
                    if (sc == '"') {
                        break;
                    }
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                i += 2;
                while (i < n && src.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) {
                    i++;
                }
                i += 2;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    // -------------------------------------------------------------------------
    // Standalone Pure-Java Generative Authorization Oracle
    // (ZERO calls to PairedAccessService, SystemScopeService, or UserAccessService)
    // -------------------------------------------------------------------------
    private static final class SeededAuthOracle {
        private static final String SRC_ROLE = "ROLE";
        private static final String SRC_USER_DIRECT = "USER_DIRECT";
        private static final String SRC_LEGACY_API_DIRECT = "LEGACY_API_DIRECT";
        private static final String SRC_LEGACY_COMPAT = "LEGACY_COMPAT";
        private static final String SRC_LEGACY_UNMIGRATED = "LEGACY_UNMIGRATED";
        private static final String STATUS_ACTIVE = "ACTIVE";
        private static final String STATUS_REVOKED = "REVOKED";

        record RevokedHandle(long userId, String perm, String systemKey, String sourceKind, String sourceId) {}
        record LegacyRow(long userId, String systemKey, long rowId) {}

        static final class RoleDef {
            final long id;
            final String code;
            Set<String> perms;
            Set<String> systems;

            RoleDef(long id, String code, Set<String> perms, Set<String> systems) {
                this.id = id;
                this.code = code;
                this.perms = new TreeSet<>(perms);
                this.systems = new TreeSet<>(systems);
            }
        }

        static final class UserDef {
            final long id;
            final String username;
            boolean enabled;
            Set<Long> roleIds;

            UserDef(long id, String username, boolean enabled, Set<Long> roleIds) {
                this.id = id;
                this.username = username;
                this.enabled = enabled;
                this.roleIds = new LinkedHashSet<>(roleIds);
            }
        }

        static final class PairRow {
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

        SeededAuthOracle(Set<String> activeSystems) {
            this.activeSystems = new TreeSet<>(activeSystems);
        }

        void registerRole(long id, String code, Set<String> perms, Set<String> systems) {
            roles.put(id, new RoleDef(id, code, perms, systems));
        }

        void registerUser(long id, String username, boolean enabled, Set<Long> roleIds) {
            users.put(id, new UserDef(id, username, enabled, roleIds));
        }

        boolean isEnabled(long userId) {
            return users.get(userId).enabled;
        }

        void setUserEnabled(long userId, boolean enabled) {
            users.get(userId).enabled = enabled;
        }

        Set<String> permissionsOf(long userId) {
            UserDef u = users.get(userId);
            Set<String> perms = new TreeSet<>();
            for (long rid : u.roleIds) {
                perms.addAll(roles.get(rid).perms);
            }
            return perms;
        }

        void addPre87LegacyScope(long userId, String systemKey, long rowId) {
            if (legacyRows.stream().noneMatch(r -> r.userId == userId && r.systemKey.equals(systemKey))) {
                legacyRows.add(new LegacyRow(userId, systemKey, rowId));
            }
        }

        void editRole(long roleId, Set<String> nextPerms, Set<String> nextSystems) {
            RoleDef role = roles.get(roleId);
            for (PairRow p : pairRows) {
                if (STATUS_ACTIVE.equals(p.status)
                        && SRC_LEGACY_COMPAT.equals(p.sourceKind)
                        && p.sourceRoleId == roleId
                        && !nextPerms.contains(p.perm)) {
                    p.status = STATUS_REVOKED;
                }
            }
            role.perms = new TreeSet<>(nextPerms);
            role.systems = new TreeSet<>(nextSystems);
        }

        void replaceUserRoles(long userId, Set<Long> nextRoleIds) {
            UserDef u = users.get(userId);
            for (long prevRid : u.roleIds) {
                if (!nextRoleIds.contains(prevRid)) {
                    for (PairRow p : pairRows) {
                        if (p.userId == userId && STATUS_ACTIVE.equals(p.status)
                                && SRC_LEGACY_COMPAT.equals(p.sourceKind)
                                && p.sourceRoleId == prevRid) {
                            p.status = STATUS_REVOKED;
                        }
                    }
                }
            }
            u.roleIds = new LinkedHashSet<>(nextRoleIds);
        }

        boolean hasActiveUserDirect(long userId, String perm, String systemKey) {
            return activeUserDirectSourceId(userId, perm, systemKey) != null;
        }

        String activeUserDirectSourceId(long userId, String perm, String systemKey) {
            return pairRows.stream()
                    .filter(p -> p.userId == userId && p.perm.equals(perm) && p.systemKey.equals(systemKey)
                            && SRC_USER_DIRECT.equals(p.sourceKind) && STATUS_ACTIVE.equals(p.status))
                    .map(p -> p.sourceId)
                    .findFirst().orElse(null);
        }

        void recordUserDirectGrant(long userId, String perm, String systemKey, String sourceId, String approvalRef) {
            PairRow existing = pairRows.stream()
                    .filter(p -> p.userId == userId && p.perm.equals(perm) && p.systemKey.equals(systemKey)
                            && SRC_USER_DIRECT.equals(p.sourceKind) && STATUS_ACTIVE.equals(p.status))
                    .findFirst().orElse(null);
            if (existing != null) {
                existing.approvalRef = approvalRef;
            } else {
                pairRows.add(new PairRow(userId, perm, systemKey, SRC_USER_DIRECT, sourceId, 0L, approvalRef, STATUS_ACTIVE));
            }
        }

        Map<String, String> activeLegacyApiSourceIds(long userId, String systemKey) {
            Map<String, String> map = new LinkedHashMap<>();
            for (PairRow p : pairRows) {
                if (p.userId == userId && p.systemKey.equals(systemKey)
                        && SRC_LEGACY_API_DIRECT.equals(p.sourceKind) && STATUS_ACTIVE.equals(p.status)) {
                    map.put(p.perm, p.sourceId);
                }
            }
            return map;
        }

        void recordLegacyApiGrant(long userId, String systemKey, Map<String, String> sourceIdsByPerm) {
            UserDef u = users.get(userId);
            boolean hasRoleScope = u.roleIds.stream().anyMatch(rid -> !roles.get(rid).systems.isEmpty());
            if (!migrationCompleted && !hasRoleScope) {
                LegacyRow existingLegacy = legacyRows.stream()
                        .filter(r -> r.userId == userId && r.systemKey.equals(systemKey))
                        .findFirst().orElse(null);
                if (existingLegacy != null) {
                    boolean hasPairedManagedLegacy = pairRows.stream().anyMatch(p ->
                            p.userId == userId && p.systemKey.equals(systemKey)
                                    && (SRC_LEGACY_COMPAT.equals(p.sourceKind) || SRC_LEGACY_API_DIRECT.equals(p.sourceKind)));
                    if (!hasPairedManagedLegacy) {
                        for (long rid : u.roleIds) {
                            RoleDef r = roles.get(rid);
                            for (String perm : r.perms) {
                                String histSrcId = "hist-legacy:" + existingLegacy.rowId + ":r" + rid + ":" + perm;
                                upsertExact(userId, perm, systemKey, SRC_LEGACY_COMPAT, histSrcId, rid, null, STATUS_ACTIVE);
                            }
                        }
                    }
                }
            }
            for (Map.Entry<String, String> e : sourceIdsByPerm.entrySet()) {
                PairRow existing = pairRows.stream()
                        .filter(p -> p.userId == userId && p.perm.equals(e.getKey()) && p.systemKey.equals(systemKey)
                                && SRC_LEGACY_API_DIRECT.equals(p.sourceKind) && STATUS_ACTIVE.equals(p.status))
                        .findFirst().orElse(null);
                if (existing == null) {
                    pairRows.add(new PairRow(userId, e.getKey(), systemKey, SRC_LEGACY_API_DIRECT,
                            e.getValue(), 0L, null, STATUS_ACTIVE));
                }
            }
            if (!migrationCompleted && legacyRows.stream().noneMatch(r -> r.userId == userId && r.systemKey.equals(systemKey))) {
                legacyRows.add(new LegacyRow(userId, systemKey, -1L));
            }
        }

        List<RevokedHandle> activeLegacyHandles(long userId, String systemKey) {
            return pairRows.stream()
                    .filter(p -> p.userId == userId && p.systemKey.equals(systemKey) && STATUS_ACTIVE.equals(p.status)
                            && (SRC_LEGACY_COMPAT.equals(p.sourceKind) || SRC_LEGACY_API_DIRECT.equals(p.sourceKind)))
                    .map(p -> new RevokedHandle(p.userId, p.perm, p.systemKey, p.sourceKind, p.sourceId))
                    .toList();
        }

        void recordLegacyApiRevoke(long userId, String systemKey) {
            for (PairRow p : pairRows) {
                if (p.userId == userId && p.systemKey.equals(systemKey) && STATUS_ACTIVE.equals(p.status)
                        && (SRC_LEGACY_COMPAT.equals(p.sourceKind) || SRC_LEGACY_API_DIRECT.equals(p.sourceKind))) {
                    p.status = STATUS_REVOKED;
                }
            }
            if (!migrationCompleted) {
                legacyRows.removeIf(r -> r.userId == userId && r.systemKey.equals(systemKey));
            }
        }

        PairRow pickRandomActiveRevocable(long userId, Random rng) {
            List<PairRow> list = pairRows.stream()
                    .filter(p -> p.userId == userId && STATUS_ACTIVE.equals(p.status))
                    .toList();
            return list.isEmpty() ? null : list.get(rng.nextInt(list.size()));
        }

        void recordPairRevoke(PairRow target) {
            target.status = STATUS_REVOKED;
            if (!migrationCompleted && (SRC_LEGACY_COMPAT.equals(target.sourceKind)
                    || SRC_LEGACY_API_DIRECT.equals(target.sourceKind))) {
                boolean anyRemaining = pairRows.stream().anyMatch(p ->
                        p.userId == target.userId && p.systemKey.equals(target.systemKey)
                                && STATUS_ACTIVE.equals(p.status)
                                && (SRC_LEGACY_COMPAT.equals(p.sourceKind) || SRC_LEGACY_API_DIRECT.equals(p.sourceKind)));
                if (!anyRemaining) {
                    legacyRows.removeIf(r -> r.userId == target.userId && r.systemKey.equals(target.systemKey));
                }
            }
        }

        void completeMigration(String batchId) {
            String prefix = "mig:" + batchId + ":";
            for (UserDef u : users.values()) {
                if (!u.enabled) {
                    continue;
                }
                Set<String> unmig = computeUnmigratedKeys(u);
                for (LegacyRow leg : new ArrayList<>(legacyRows)) {
                    if (leg.userId != u.id) {
                        continue;
                    }
                    for (long rid : u.roleIds) {
                        RoleDef r = roles.get(rid);
                        for (String perm : r.perms) {
                            if (unmig.contains(perm + "|" + leg.systemKey)) {
                                String srcId = prefix + "legacy:" + leg.rowId + ":r" + rid + ":" + perm;
                                upsertExact(u.id, perm, leg.systemKey, SRC_LEGACY_COMPAT, srcId, rid, null, STATUS_ACTIVE);
                            }
                        }
                    }
                }
            }
            migrationCompleted = true;
        }

        private Set<String> computeUnmigratedKeys(UserDef u) {
            if (!u.enabled || migrationCompleted) {
                return Set.of();
            }
            boolean hasRoleScope = u.roleIds.stream().anyMatch(rid -> !roles.get(rid).systems.isEmpty());
            if (hasRoleScope) {
                return Set.of();
            }
            Set<String> managed = pairRows.stream()
                    .filter(p -> p.userId == u.id
                            && (SRC_LEGACY_COMPAT.equals(p.sourceKind) || SRC_LEGACY_API_DIRECT.equals(p.sourceKind)))
                    .map(p -> p.systemKey)
                    .collect(Collectors.toSet());
            Set<String> perms = permissionsOf(u.id);
            Set<String> keys = new TreeSet<>();
            for (LegacyRow leg : legacyRows) {
                if (leg.userId == u.id && activeSystems.contains(leg.systemKey) && !managed.contains(leg.systemKey)) {
                    for (String perm : perms) {
                        keys.add(perm + "|" + leg.systemKey);
                    }
                }
            }
            return keys;
        }

        Map<String, List<String>> expectedSystemsByPermission(long userId) {
            Map<String, TreeSet<String>> byPerm = new TreeMap<>();
            for (String key : expectedActiveSourceKeys(userId)) {
                String[] parts = key.split("\\|", 4);
                byPerm.computeIfAbsent(parts[0], ignored -> new TreeSet<>()).add(parts[1]);
            }
            Map<String, List<String>> out = new LinkedHashMap<>();
            byPerm.forEach((p, s) -> out.put(p, List.copyOf(s)));
            return out;
        }

        Set<String> expectedActiveSourceKeys(long userId) {
            UserDef u = users.get(userId);
            if (u == null || !u.enabled) {
                return Set.of();
            }
            Set<String> userPerms = permissionsOf(userId);
            Set<String> keys = new TreeSet<>();
            boolean hasRoleScope = false;

            for (long rid : u.roleIds) {
                RoleDef r = roles.get(rid);
                if (!r.systems.isEmpty()) {
                    hasRoleScope = true;
                }
                for (String sys : r.systems) {
                    if (!activeSystems.contains(sys)) {
                        continue;
                    }
                    for (String perm : r.perms) {
                        keys.add(perm + "|" + sys + "|" + SRC_ROLE + "|" + r.id);
                    }
                }
            }

            Set<String> currentLegacy = legacyRows.stream()
                    .filter(r -> r.userId == userId)
                    .map(LegacyRow::systemKey)
                    .collect(Collectors.toSet());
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
                    if (!migrationCompleted && !currentLegacy.contains(p.systemKey)) {
                        continue;
                    }
                    RoleDef r = roles.get(p.sourceRoleId);
                    if (r == null || !u.roleIds.contains(r.id) || !r.perms.contains(p.perm)) {
                        continue;
                    }
                    keys.add(p.perm + "|" + p.systemKey + "|" + SRC_LEGACY_COMPAT + "|" + p.sourceId);
                } else {
                    keys.add(p.perm + "|" + p.systemKey + "|" + p.sourceKind + "|" + p.sourceId);
                }
            }

            if (!migrationCompleted && !hasRoleScope) {
                for (String sys : currentLegacy) {
                    if (!activeSystems.contains(sys) || managedLegacySystems.contains(sys)) {
                        continue;
                    }
                    for (String perm : userPerms) {
                        keys.add(perm + "|" + sys + "|" + SRC_LEGACY_UNMIGRATED + "|legacy:" + userId + ":" + sys);
                    }
                }
            }
            return keys;
        }

        private void upsertExact(long userId, String perm, String systemKey, String sourceKind,
                                 String sourceId, long sourceRoleId, String approvalRef, String status) {
            PairRow existing = pairRows.stream()
                    .filter(p -> p.userId == userId && p.perm.equals(perm) && p.systemKey.equals(systemKey)
                            && p.sourceKind.equals(sourceKind) && p.sourceId.equals(sourceId)
                            && p.sourceRoleId == sourceRoleId)
                    .findFirst().orElse(null);
            if (existing == null) {
                pairRows.add(new PairRow(userId, perm, systemKey, sourceKind, sourceId, sourceRoleId, approvalRef, status));
            } else {
                existing.status = status;
                existing.approvalRef = approvalRef;
            }
        }
    }
}
