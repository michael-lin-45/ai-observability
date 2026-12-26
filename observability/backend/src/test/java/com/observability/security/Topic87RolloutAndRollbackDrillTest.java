package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.display.DashboardTemplateDtos;
import com.observability.display.DashboardTemplateService;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.CachedMetricQueryService;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.MetricObservation;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.MetricSystemScopes;
import com.observability.metrics.RagHitRateProjection;
import com.observability.metrics.SqlMetricQueryAdapter;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.LogEntity;
import com.observability.model.ObsDashboardTemplate;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.ObsSystemCapability;
import com.observability.model.ObsUserSystemScope;
import com.observability.model.Session;
import com.observability.model.SpanEntity;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.DashboardTemplateRepository;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricFactRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.SecurityAuditEventRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SpanRepository;
import com.observability.repository.SystemCapabilityRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.security.dto.RoleAccessCommitRequest;
import com.observability.security.dto.RoleAccessPreviewRequest;
import com.observability.security.dto.RoleAccessPreviewResponse;
import com.observability.service.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topic 87 Phase P5 Backend Rollout/Rollback Drills (E01–E06).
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
@org.springframework.context.annotation.Import(com.observability.support.MockMvcWithoutNonBlockingTransport.class)
class Topic87RolloutAndRollbackDrillTest {

    private static final String BOOTSTRAP_USER = "p5-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BOOTSTRAP_PASS = "P5Admin!" + UUID.randomUUID().toString().substring(0, 12);
    private static final String TEST_PASS = "P5User!" + UUID.randomUUID().toString().substring(0, 12);
    private static final AtomicInteger SEQ = new AtomicInteger();

    private static final String SYS_A = "mobile-bank-jiuwen-java";
    private static final String SYS_B = "credit-card";
    private static final String SYS_C = "sentinel-c";
    private static final String CAP_BENEFITS = "credit.benefits.query";
    private static final String SENTINEL_SECRET = "SENTINEL_C_SECRET_731";

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:p5-drills-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USER);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASS);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObsSystemRepository systemRepository;
    @Autowired private SystemDirectory systemDirectory;
    @Autowired private AuthUserRepository userRepository;
    @Autowired private AuthRoleRepository roleRepository;
    @Autowired private AuthPermissionRepository permissionRepository;
    @Autowired private RoleSystemScopeRepository roleSystemScopeRepository;
    @Autowired private UserScopePairRepository userScopePairRepository;
    @Autowired private UserSystemScopeRepository userSystemScopeRepository;
    @Autowired private SecurityAuditEventRepository auditRepository;
    @Autowired private MetricFactRepository metricFactRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private SpanRepository spanRepository;
    @Autowired private LogRepository logRepository;
    @Autowired private SystemCapabilityRepository capabilityRepository;
    @Autowired private DashboardTemplateRepository templateRepository;
    @Autowired private DashboardTemplateService templateService;
    @Autowired private SqlMetricQueryAdapter sqlMetricQueryAdapter;
    @Autowired private BackendMetricCatalog metricCatalog;
    @Autowired private AccessRevisionService accessRevisionService;
    @Autowired private AccessMigrationService accessMigrationService;
    @Autowired private RoleAccessService roleAccessService;
    @Autowired private UserAccessService userAccessService;
    @Autowired private SettingsService settingsService;

    private AuthUser superAdmin;
    private CurrentUserPrincipal superPrincipal;

    @BeforeEach
    void setupFixtures() {
        accessRevisionService.setUnavailableForTest(false);
        ensureSystem(SYS_A, "Mobile Bank A");
        ensureSystem(SYS_B, "Credit Card B");
        ensureSystem(SYS_C, "Sentinel C");
        settingsService.updateRollupPolicy(Map.of(SYS_A, true, SYS_B, true, SYS_C, true));
        ensureMigrationReady();
        templateService.ensureDefaultTemplateMigrated();
        superAdmin = userRepository.findByUsername(BOOTSTRAP_USER).orElseThrow();
        superAdmin.setMustChangePassword(false);
        superAdmin = userRepository.saveAndFlush(superAdmin);
        superPrincipal = CurrentUserPrincipal.from(superAdmin);
    }

    @AfterEach
    void cleanup() {
        accessRevisionService.setUnavailableForTest(false);
        ensureMigrationReady();
        metricFactRepository.deleteAll();
        logRepository.deleteAll();
        spanRepository.deleteAll();
        sessionRepository.deleteAll();
        jdbcTemplate.update("DELETE FROM obs_user_dashboard_binding");
        jdbcTemplate.update("DELETE FROM obs_role_dashboard_binding");
        jdbcTemplate.update("DELETE FROM obs_dashboard_template_preview");
        jdbcTemplate.update("DELETE FROM obs_dashboard_template_version WHERE template_id IN (SELECT id FROM obs_dashboard_template WHERE system_default = FALSE)");
        jdbcTemplate.update("DELETE FROM obs_dashboard_template WHERE system_default = FALSE");
        jdbcTemplate.update("DELETE FROM obs_system_capability");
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
        jdbcTemplate.update("DELETE FROM obs_system WHERE system_key LIKE 'bench-sys-%'");
    }

    // -------------------------------------------------------------------------
    // E01: Migration interruption/restart & concurrent replay idempotency
    // -------------------------------------------------------------------------
    @Test
    void e01_migrationInterruptionRestartAndConcurrentReplay() throws Exception {
        long startNanos = System.nanoTime();

        AuthRole r1 = createRole("E01_R1", Set.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ), Set.of());
        AuthRole r2 = createRole("E01_R2", Set.of(PermissionCodes.OBS_TRACE_READ), Set.of());
        AuthUser u1 = createUser("e01-u1", Set.of(r1));
        AuthUser u2 = createUser("e01-u2", Set.of(r1, r2));
        legacyGrant(u1.getId(), SYS_A);
        legacyGrant(u2.getId(), SYS_A);
        legacyGrant(u2.getId(), SYS_B);

        // 1. Capture baseline & initial expand
        var baseline = accessMigrationService.captureBaseline(superPrincipal);
        var exp1 = accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId());
        assertThat(exp1.insertedCount()).isEqualTo(8); // u1: 2 perms*1 sys=2; u2: 3 perms*2 sys=6

        // 2. Simulate mid-flight interruption / partial rollback by deleting half of expanded rows
        jdbcTemplate.update("DELETE FROM obs_user_scope_pair WHERE user_id = ? AND system_key = ?", u2.getId(), SYS_B);
        assertThat(userScopePairRepository.count()).isEqualTo(5L);

        // 3. Retry expand + duplicate replay + concurrent replay
        var expRetry = accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId());
        assertThat(expRetry.insertedCount()).isEqualTo(3);
        var expDup = accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId());
        assertThat(expDup.insertedCount()).isZero();

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Callable<AccessMigrationService.ExpandReport>> tasks = List.of(
                    () -> accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId()),
                    () -> accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId()),
                    () -> accessMigrationService.expandLegacyPairs(superPrincipal, baseline.batchId())
            );
            List<Future<AccessMigrationService.ExpandReport>> futures = pool.invokeAll(tasks);
            for (Future<AccessMigrationService.ExpandReport> f : futures) {
                assertThat(f.get().insertedCount()).isZero();
            }
        } finally {
            pool.shutdownNow();
        }

        // 4. Shadow diff must pass with addedCount == 0, lostCount == 0
        var diff = accessMigrationService.runShadowDiff(superPrincipal, baseline.batchId(), null, null);
        assertThat(diff.passed()).isTrue();
        assertThat(diff.addedCount()).isZero();
        assertThat(diff.lostCount()).isZero();

        // 5. Assert zero duplicate obs_user_scope_pair rows and zero duplicate bindings
        Integer dupPairs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ("
                        + "SELECT user_id, system_key, permission_code, source_kind, source_id, source_role_id, COUNT(*) c "
                        + "FROM obs_user_scope_pair "
                        + "GROUP BY user_id, system_key, permission_code, source_kind, source_id, source_role_id "
                        + "HAVING COUNT(*) > 1) t",
                Integer.class);
        assertThat(dupPairs).isZero();
        assertThat(userScopePairRepository.count()).isEqualTo(8L);

        Integer dupRoleBindings = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM (SELECT role_id, COUNT(*) c FROM obs_role_dashboard_binding GROUP BY role_id HAVING COUNT(*) > 1) t",
                Integer.class);
        Integer dupUserBindings = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM (SELECT user_id, COUNT(*) c FROM obs_user_dashboard_binding GROUP BY user_id HAVING COUNT(*) > 1) t",
                Integer.class);
        assertThat(dupRoleBindings).isZero();
        assertThat(dupUserBindings).isZero();

        // 6. Cutover succeeds once; duplicate cutover is refused cleanly without corrupting state
        var cutover = accessMigrationService.cutover(superPrincipal, baseline.batchId());
        assertThat(cutover.status()).isEqualTo("COMPLETED");
        assertThatThrownBy(() -> accessMigrationService.cutover(superPrincipal, baseline.batchId()))
                .isInstanceOf(SecurityAdminException.class)
                .hasMessage("MIGRATION_ALREADY_COMPLETED");

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        System.out.printf("[P5-DRILL] E01 PASS elapsedMs=%d pairs=%d added=%d lost=%d%n",
                elapsedMs, userScopePairRepository.count(), diff.addedCount(), diff.lostCount());
    }

    // -------------------------------------------------------------------------
    // E02: Revoke then rollback NEVER resurrects access + audit operation key
    // -------------------------------------------------------------------------
    @Test
    void e02_revokeThenRollbackNeverResurrectsAccess() throws Exception {
        long startNanos = System.nanoTime();

        AuthRole role = createRole("E02_AB_READER",
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ),
                Set.of(SYS_A, SYS_B));
        AuthUser abc = createUser("abc-e02", Set.of(role));
        MockHttpSession session = login(abc.getUsername(), TEST_PASS);

        // Create and bind a custom template so we can disable it during rollback simulation
        ObsDashboardTemplate customTpl = templateRepository.saveAndFlush(ObsDashboardTemplate.builder()
                .code("e02-custom-" + SEQ.incrementAndGet())
                .nameZh("E02 Custom")
                .nameEn("E02 Custom")
                .draftPayloadJson("{\"zones\":[]}")
                .status(ObsDashboardTemplate.STATUS_PUBLISHED)
                .systemDefault(false)
                .publishedVersion(1)
                .createdBy(BOOTSTRAP_USER)
                .updatedBy(BOOTSTRAP_USER)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build());

        // Initially B is readable
        mockMvc.perform(get("/api/v1/metrics/query")
                        .param("metricId", "REL-016")
                        .param("systemKey", SYS_B)
                        .session(session))
                .andExpect(status().isOk());

        // Revoke B via unified RoleAccessService preview -> commit path
        RoleAccessPreviewResponse preview = roleAccessService.previewAccess(
                superPrincipal, role.getId(),
                new RoleAccessPreviewRequest(
                        List.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ),
                        List.of(SYS_A), null, null, role.getVersion()),
                null);
        roleAccessService.commitAccess(
                superPrincipal, role.getId(),
                new RoleAccessCommitRequest(
                        List.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ),
                        List.of(SYS_A), null, null,
                        preview.previewId(), role.getVersion(), "e02-revoke-" + UUID.randomUUID()),
                null);

        // Old session was immediately invalidated on revocation (401 AUTH_REQUIRED)
        mockMvc.perform(get("/api/v1/metrics/query")
                        .param("metricId", "REL-016")
                        .param("systemKey", SYS_B)
                        .session(session))
                .andExpect(status().isUnauthorized());

        // Re-login with fresh session: revoked B is immediately denied with 403 SYSTEM_SCOPE_FORBIDDEN
        MockHttpSession freshSession = login(abc.getUsername(), TEST_PASS);
        MvcResult deniedBeforeRollback = mockMvc.perform(get("/api/v1/metrics/query")
                        .param("metricId", "REL-016")
                        .param("systemKey", SYS_B)
                        .session(freshSession))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(deniedBeforeRollback.getResponse().getContentAsString()).contains("ACCESS_DENIED");

        // Verify SecurityAuditService retained "operation" in SYSTEM_SCOPE_DENIED details without dropping it
        assertThat(auditRepository.findAll()).anySatisfy(ev -> {
            assertThat(ev.getAction()).isEqualTo("SYSTEM_SCOPE_DENIED");
            assertThat(ev.getTargetId()).isEqualTo(SYS_B);
            assertThat(ev.getDetailsJson()).contains("\"operation\":\"OBS_METRICS_READ\"");
        });

        // Simulate rollback: disable custom template + set multi-system migration gate to IN_PROGRESS
        templateService.disableTemplate(superPrincipal, customTpl.getId(),
                new DashboardTemplateDtos.DisableRequest(customTpl.getVersion(), true), null);
        jdbcTemplate.update("UPDATE obs_migration_state SET state = 'IN_PROGRESS' WHERE migration_key = 'session-identity-v1'");

        // Legacy single-key query for revoked B MUST STILL return 403 SYSTEM_SCOPE_FORBIDDEN!
        MvcResult deniedAfterRollback = mockMvc.perform(get("/api/v1/metrics/query")
                        .param("metricId", "REL-016")
                        .param("systemKey", SYS_B)
                        .session(freshSession))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(deniedAfterRollback.getResponse().getContentAsString()).contains("ACCESS_DENIED");

        // Authorized A single-key query still works during rollback
        mockMvc.perform(get("/api/v1/metrics/query")
                        .param("metricId", "REL-016")
                        .param("systemKey", SYS_A)
                        .session(freshSession))
                .andExpect(status().isOk());

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        System.out.printf("[P5-DRILL] E02 PASS elapsedMs=%d%n", elapsedMs);
    }

    // -------------------------------------------------------------------------
    // E03: Cache rebuild & AccessRevisionService unavailable fails closed
    // -------------------------------------------------------------------------
    @Test
    @SuppressWarnings("unchecked")
    void e03_cacheRebuildAndAccessRevisionUnavailableFailsClosed() throws Exception {
        long startNanos = System.nanoTime();

        AuthRole role = createRole("E03_READER",
                Set.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ),
                Set.of(SYS_A));
        AuthUser user = createUser("e03-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        Map<String, String> fakeRedis = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenAnswer(inv -> fakeRedis.get(inv.getArgument(0)));
        Mockito.doAnswer(inv -> {
            fakeRedis.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));

        ObjectProvider<BackendMetricCatalog> catalogProvider = mock(ObjectProvider.class);
        when(catalogProvider.getIfAvailable(any())).thenReturn(metricCatalog);
        CachedMetricQueryService cacheService = new CachedMetricQueryService(
                redisTemplate, objectMapper, new com.observability.redis.ObservabilityRedisKeys("test-p5-e03"),
                catalogProvider,
                Duration.ofMinutes(5), Duration.ofMinutes(10), Duration.ofSeconds(30),
                Duration.ofSeconds(2), 262144);
        cacheService.setAccessRevisionService(accessRevisionService);

        Instant t1 = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        Instant t0 = t1.minusSeconds(300);
        long rev = accessRevisionService.currentAccessRevision();
        MetricQuery q = new MetricQuery("REL-016", metricCatalog.describe("REL-016").canonicalName(),
                t0, t1, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A))
                .withSystemKey(SYS_A)
                .withScopeMetadata(PermissionCodes.OBS_METRICS_READ, "SYSTEM", rev, 1L, "v1");

        MetricPoint pt = new MetricPoint(t1, 120.0, 120.0, 120.0, null, null, null, Map.of("system_key", SYS_A), SYS_A);
        MetricQueryResult uncached = new MetricQueryResult("REL-016", q.canonicalName(), "5m",
                List.of(pt), MetricDataStatus.FRESH, Instant.now(), 0, "sql");

        AtomicInteger loaderCalls = new AtomicInteger();
        MetricQueryResult missResult = cacheService.query(q, () -> {
            loaderCalls.incrementAndGet();
            return uncached;
        });
        MetricQueryResult hitResult = cacheService.query(q, () -> {
            loaderCalls.incrementAndGet();
            return uncached;
        });
        assertThat(loaderCalls.get()).isEqualTo(1);
        assertThat(hitResult.points()).hasSize(1);
        assertThat(hitResult.points().get(0).value()).isEqualTo(missResult.points().get(0).value());

        try {
            // 1. Even with warm cache, unavailable AccessRevisionService MUST fail closed (never serve stale cache)
            accessRevisionService.setUnavailableForTest(true);
            assertThatThrownBy(() -> cacheService.query(q, () -> uncached))
                    .isInstanceOf(AccessDeniedException.class);

            // 2. Clear cache and verify cold read + HTTP endpoints also fail closed (403)
            fakeRedis.clear();
            assertThatThrownBy(() -> cacheService.query(q, () -> uncached))
                    .isInstanceOf(AccessDeniedException.class);
            mockMvc.perform(get("/api/v1/metrics/query")
                            .param("metricId", "REL-016")
                            .param("systemKey", SYS_A)
                            .session(session))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/logs")
                            .param("systemKey", SYS_A)
                            .session(session))
                    .andExpect(status().isForbidden());
        } finally {
            accessRevisionService.setUnavailableForTest(false);
        }

        // 3. After recovery, cache rebuilds cleanly and HTTP succeeds
        MetricQueryResult rebuilt = cacheService.query(q, () -> {
            loaderCalls.incrementAndGet();
            return uncached;
        });
        assertThat(loaderCalls.get()).isEqualTo(2);
        assertThat(rebuilt.points().get(0).value()).isEqualTo(120.0);
        mockMvc.perform(get("/api/v1/metrics/query")
                        .param("metricId", "REL-016")
                        .param("systemKey", SYS_A)
                        .session(session))
                .andExpect(status().isOk());

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        System.out.printf("[P5-DRILL] E03 PASS elapsedMs=%d%n", elapsedMs);
    }

    // -------------------------------------------------------------------------
    // E04: Legacy baseline & machine ingest/alert unaffected by human scopes
    // -------------------------------------------------------------------------
    @Test
    void e04_legacyBaselineAndMachineIngestAlertUnaffected() throws Exception {
        long startNanos = System.nanoTime();

        Instant obsTime = Instant.now().truncatedTo(ChronoUnit.MINUTES).minusSeconds(60);
        Instant from = obsTime.minusSeconds(300);
        Instant to = obsTime.plusSeconds(60);

        ingestCounterFact("REL-016", SYS_A, obsTime, 120.0);
        ingestCounterFact("REL-016", SYS_B, obsTime, 80.0);
        ingestCounterFact("REL-016", SYS_C, obsTime, 731.0);

        AuthRole roleAB = createRole("E04_AB_READER",
                Set.of(PermissionCodes.OBS_METRICS_READ),
                Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("e04-user", Set.of(roleAB));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        // Legacy single-system query (systemKey=A) -> exact 120.0
        JsonNode singleA = getJson(session, "/api/v1/metrics/query?metricId=REL-016&systemKey=" + SYS_A
                + "&from=" + from + "&to=" + to + "&step=5m");
        assertThat(singleA.at("/data/points/0/value").asDouble()).isCloseTo(120.0, within(1e-6));

        // All-authorized query (systemKey omitted) -> exact A+B = 200.0 (never includes C=731)
        JsonNode allAuthorized = getJson(session, "/api/v1/metrics/query?metricId=REL-016"
                + "&from=" + from + "&to=" + to + "&step=5m");
        assertThat(allAuthorized.at("/data/aggregatedValue").asDouble()).isCloseTo(200.0, within(1e-6));
        assertThat(toStringList(allAuthorized.at("/meta/applied_systems")))
                .containsExactlyInAnyOrder(SYS_A, SYS_B)
                .doesNotContain(SYS_C);

        // Machine path (MetricSystemScopes.machineSystemKeys) sees ALL registered systems including C
        List<String> machineKeys = MetricSystemScopes.machineSystemKeys(systemDirectory);
        assertThat(machineKeys).contains(SYS_A, SYS_B, SYS_C);

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        System.out.printf("[P5-DRILL] E04 PASS elapsedMs=%d machineSystems=%d%n", elapsedMs, machineKeys.size());
    }

    // -------------------------------------------------------------------------
    // E05: Multi-system scale benchmark (1, 2, 10, 50) & over-budget 51 -> 400
    // -------------------------------------------------------------------------
    @Test
    void e05_multiSystemScaleBenchmark1_2_10_50AndOverBudget51() throws Exception {
        long startNanos = System.nanoTime();

        Instant obsTime = Instant.now().truncatedTo(ChronoUnit.MINUTES).minusSeconds(60);
        Instant from = obsTime.minusSeconds(300);
        Instant to = obsTime.plusSeconds(60);

        List<String> benchSystems = new ArrayList<>();
        for (int i = 1; i <= 51; i++) {
            String key = String.format("bench-sys-%02d", i);
            ensureSystem(key, "Bench System " + i);
            ingestCounterFact("REL-016", key, obsTime, 10.0);
            benchSystems.add(key);
        }

        AuthRole benchRole = createRole("E05_BENCH_51",
                Set.of(PermissionCodes.OBS_METRICS_READ),
                new LinkedHashSet<>(benchSystems));
        AuthUser benchUser = createUser("e05-bench", Set.of(benchRole));
        MockHttpSession session = login(benchUser.getUsername(), TEST_PASS);

        int[] tiers = {1, 2, 10, 50};
        Map<String, Object> benchmarkReport = new LinkedHashMap<>();
        List<Map<String, Object>> tierResults = new ArrayList<>();

        for (int tier : tiers) {
            List<String> subset = benchSystems.subList(0, tier);
            String body = objectMapper.writeValueAsString(Map.of(
                    "metricIds", List.of("REL-016"),
                    "systemKeys", subset,
                    "from", from.toString(),
                    "to", to.toString(),
                    "step", "5m"));

            // 3 warmups (capture first call as cold latency)
            double coldMs = 0.0;
            for (int w = 0; w < 3; w++) {
                long t0 = System.nanoTime();
                MvcResult res = mockMvc.perform(post("/api/v1/metrics/query/batch")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)
                                .session(session))
                        .andExpect(status().isOk())
                        .andReturn();
                double ms = (System.nanoTime() - t0) / 1_000_000.0;
                if (w == 0) {
                    coldMs = ms;
                }
                JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
                assertThat(json.at("/meta/applied_systems").size()).isEqualTo(tier);
            }

            // 30 measured calls
            Runtime rt = Runtime.getRuntime();
            long heapBefore = rt.totalMemory() - rt.freeMemory();
            double[] samplesMs = new double[30];
            for (int i = 0; i < 30; i++) {
                long t0 = System.nanoTime();
                mockMvc.perform(post("/api/v1/metrics/query/batch")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)
                                .session(session))
                        .andExpect(status().isOk());
                samplesMs[i] = (System.nanoTime() - t0) / 1_000_000.0;
            }
            long heapAfter = rt.totalMemory() - rt.freeMemory();
            long heapDeltaBytes = heapAfter - heapBefore;

            double sum = 0.0;
            for (double v : samplesMs) {
                sum += v;
            }
            double meanMs = sum / samplesMs.length;
            double[] sorted = Arrays.copyOf(samplesMs, samplesMs.length);
            Arrays.sort(sorted);
            double p95Ms = sorted[(int) Math.ceil(0.95 * sorted.length) - 1];

            Map<String, Object> tierEntry = new LinkedHashMap<>();
            tierEntry.put("systemCount", tier);
            tierEntry.put("warmups", 3);
            tierEntry.put("measuredCalls", 30);
            tierEntry.put("coldMs", round2(coldMs));
            tierEntry.put("warmMeanMs", round2(meanMs));
            tierEntry.put("warmP95Ms", round2(p95Ms));
            tierEntry.put("heapDeltaBytes", heapDeltaBytes);
            tierResults.add(tierEntry);

            System.out.printf("[P5-BENCH] systems=%d coldMs=%.2f warmMeanMs=%.2f warmP95Ms=%.2f heapDeltaKB=%.1f%n",
                    tier, coldMs, meanMs, p95Ms, heapDeltaBytes / 1024.0);
        }

        // 51 explicit systems -> HTTP 400 SYSTEM_KEYS_LIMIT_EXCEEDED (never truncates to 50 or widens!)
        String body51 = objectMapper.writeValueAsString(Map.of(
                "metricIds", List.of("REL-016"),
                "systemKeys", benchSystems,
                "from", from.toString(),
                "to", to.toString(),
                "step", "5m"));
        MvcResult res51 = mockMvc.perform(post("/api/v1/metrics/query/batch")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body51)
                        .session(session))
                .andExpect(status().isBadRequest())
                .andReturn();
        assertThat(res51.getResponse().getContentAsString()).contains("SYSTEM_KEYS_LIMIT_EXCEEDED");

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        benchmarkReport.put("tiers", tierResults);
        benchmarkReport.put("overBudget51HttpStatus", res51.getResponse().getStatus());
        benchmarkReport.put("overBudget51ErrorCode", "SYSTEM_KEYS_LIMIT_EXCEEDED");
        benchmarkReport.put("elapsedMs", elapsedMs);

        Path outPath = Path.of(System.getProperty("observability.build.dir", "target"), "p5-e05-benchmark.json");
        Files.createDirectories(outPath.getParent());
        Files.writeString(outPath, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(benchmarkReport));

        System.out.printf("[P5-DRILL] E05 PASS elapsedMs=%d overBudget51=400(SYSTEM_KEYS_LIMIT_EXCEEDED)%n", elapsedMs);
    }

    // -------------------------------------------------------------------------
    // E06: Isolated A+B & Sentinel C=731 end-to-end across all read surfaces + rollback
    // -------------------------------------------------------------------------
    @Test
    void e06_isolatedMultiSystemABAndSentinelC731EndToEndAndRollback() throws Exception {
        long startNanos = System.nanoTime();

        // Register capability: B supports credit.benefits.query, A does not
        upsertCapability(SYS_A, CAP_BENEFITS, ObsSystemCapability.STATUS_UNSUPPORTED);
        upsertCapability(SYS_B, CAP_BENEFITS, ObsSystemCapability.STATUS_SUPPORTED);

        Instant obsTime = Instant.now().truncatedTo(ChronoUnit.MINUTES).minusSeconds(60);
        Instant from = obsTime.minusSeconds(300);
        Instant to = obsTime.plusSeconds(60);

        // Seed controlled facts:
        // A: REL-016=120, RUN-004=180ms (count=5, sum=900), QLT-011=2/10 (raw hits: count=10, sum=8)
        // B: REL-016=80,  RUN-004=NO_DATA,                  QLT-011=1/2  (raw hits: count=2,  sum=1)
        // C: REL-016=731, RUN-004=731ms,                    QLT-011=731/731 (raw hits: count=731, sum=0)
        ingestCounterFact("REL-016", SYS_A, obsTime, 120.0);
        ingestCounterFact("REL-016", SYS_B, obsTime, 80.0);
        ingestCounterFact("REL-016", SYS_C, obsTime, 731.0);

        ingestLatencyFact("RUN-004", SYS_A, obsTime, 180.0, 5.0, 900.0);
        ingestLatencyFact("RUN-004", SYS_C, obsTime, 731.0, 1.0, 731.0);

        ingestRagHitFact(SYS_A, obsTime, 10.0, 8.0);
        ingestRagHitFact(SYS_B, obsTime, 2.0, 1.0);
        ingestRagHitFact(SYS_C, obsTime, 731.0, 0.0);

        // Seed sessions
        saveSession(SYS_A, "prod-a", "sess-a-1", obsTime);
        saveSession(SYS_B, "prod-b", "sess-b-1", obsTime);
        saveSession(SYS_C, "prod-c", SENTINEL_SECRET, obsTime);

        // Seed traces: T_AB (A+B) and T_AC (A+C)
        String traceAB = "aaaaaaaaaaaaaaaaaaaaaaaaaaaa0001";
        String traceAC = "cccccccccccccccccccccccccccc0731";
        saveSpan(traceAB, "sp-ab-1", SYS_A, obsTime, "L0-DomainRouter");
        saveSpan(traceAB, "sp-ab-2", SYS_B, obsTime.plusSeconds(1), "L1-CreditBenefits");
        saveSpan(traceAC, "sp-ac-1", SYS_A, obsTime.plusSeconds(2), "L0-DomainRouter");
        saveSpan(traceAC, "sp-ac-2", SYS_C, obsTime.plusSeconds(3), SENTINEL_SECRET);

        // Seed logs
        saveLog(SYS_A, traceAB, obsTime, "INFO", "A normal event");
        saveLog(SYS_B, traceAB, obsTime.plusSeconds(1), "INFO", "B benefits query event");
        saveLog(SYS_C, traceAC, obsTime.plusSeconds(2), "ERROR", "C leak " + SENTINEL_SECRET);

        // Ordinary user abc: A+B read only, NO admin/raw perms
        AuthRole roleAB = createRole("E06_ORDINARY_AB",
                Set.of(PermissionCodes.OBS_DASHBOARD_READ,
                        PermissionCodes.OBS_METRICS_READ,
                        PermissionCodes.OBS_SESSION_READ,
                        PermissionCodes.OBS_TRACE_READ,
                        PermissionCodes.OBS_LOG_READ,
                        PermissionCodes.OBS_INSIGHT_READ),
                Set.of(SYS_A, SYS_B));
        AuthUser abc = createUser("abc-e06", Set.of(roleAB));
        MockHttpSession session = login(abc.getUsername(), TEST_PASS);

        // Create a custom template to disable later during rollback verification
        ObsDashboardTemplate customTpl = templateRepository.saveAndFlush(ObsDashboardTemplate.builder()
                .code("e06-custom-" + SEQ.incrementAndGet())
                .nameZh("E06 Custom")
                .nameEn("E06 Custom")
                .draftPayloadJson("{\"zones\":[]}")
                .status(ObsDashboardTemplate.STATUS_PUBLISHED)
                .systemDefault(false)
                .publishedVersion(1)
                .createdBy(BOOTSTRAP_USER)
                .updatedBy(BOOTSTRAP_USER)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build());

        // Verify all read surfaces before rollback
        verifyE06SurfacesAndSentinelIsolation(session, from, to, traceAB, traceAC);

        // Query A+C -> 403 across endpoints
        mockMvc.perform(get("/api/v1/metrics/query")
                        .param("metricId", "REL-016")
                        .param("systemKeys", SYS_A, SYS_C)
                        .session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/logs")
                        .param("systemKeys", SYS_A, SYS_C)
                        .session(session))
                .andExpect(status().isForbidden());

        // Simulate template disable/rollback -> re-verify A, B, A+B and C=731 isolation still 100% hold!
        templateService.disableTemplate(superPrincipal, customTpl.getId(),
                new DashboardTemplateDtos.DisableRequest(customTpl.getVersion(), true), null);

        verifyE06SurfacesAndSentinelIsolation(session, from, to, traceAB, traceAC);

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        System.out.printf("[P5-DRILL] E06 PASS elapsedMs=%d%n", elapsedMs);
    }

    private void verifyE06SurfacesAndSentinelIsolation(
            MockHttpSession session, Instant from, Instant to, String traceAB, String traceAC) throws Exception {
        // 1. Single A, Single B, A+B, B+A+A on batch metrics
        String batchA = objectMapper.writeValueAsString(Map.of(
                "metricIds", List.of("REL-016", "RUN-004", "QLT-011"),
                "systemKey", SYS_A, "from", from.toString(), "to", to.toString(), "step", "5m"));
        String batchB = objectMapper.writeValueAsString(Map.of(
                "metricIds", List.of("REL-016", "RUN-004", "QLT-011"),
                "systemKey", SYS_B, "from", from.toString(), "to", to.toString(), "step", "5m"));
        String batchAB = objectMapper.writeValueAsString(Map.of(
                "metricIds", List.of("REL-016", "RUN-004", "QLT-011"),
                "systemKeys", List.of(SYS_A, SYS_B), "from", from.toString(), "to", to.toString(), "step", "5m"));
        String batchBAA = objectMapper.writeValueAsString(Map.of(
                "metricIds", List.of("REL-016", "RUN-004", "QLT-011"),
                "systemKeys", List.of(SYS_B, SYS_A, SYS_A), "from", from.toString(), "to", to.toString(), "step", "5m"));

        String rawA = postJsonRaw(session, "/api/v1/metrics/query/batch", batchA);
        String rawB = postJsonRaw(session, "/api/v1/metrics/query/batch", batchB);
        String rawAB = postJsonRaw(session, "/api/v1/metrics/query/batch", batchAB);
        String rawBAA = postJsonRaw(session, "/api/v1/metrics/query/batch", batchBAA);
        assertNoSentinelLeak(rawA, rawB, rawAB, rawBAA);

        JsonNode jsonA = objectMapper.readTree(rawA);
        JsonNode jsonB = objectMapper.readTree(rawB);
        JsonNode jsonAB = objectMapper.readTree(rawAB);
        JsonNode jsonBAA = objectMapper.readTree(rawBAA);

        assertThat(jsonA.at("/data/REL-016/points/0/value").asDouble()).isCloseTo(120.0, within(1e-6));
        assertThat(jsonB.at("/data/REL-016/points/0/value").asDouble()).isCloseTo(80.0, within(1e-6));

        for (JsonNode multi : List.of(jsonAB, jsonBAA)) {
            assertThat(toStringList(multi.at("/meta/applied_systems"))).containsExactly(SYS_B, SYS_A);
            // REL-016 = 120 + 80 = 200
            assertThat(multi.at("/data/REL-016/coverage").asText()).isEqualTo("FULL");
            assertThat(multi.at("/data/REL-016/aggregatedValue").asDouble()).isCloseTo(200.0, within(1e-6));
            // RUN-004: A=180ms, B=NO_DATA -> PARTIAL, aggregatedValue=null, partialValue=180, contributing=[A]
            assertThat(multi.at("/data/RUN-004/coverage").asText()).isEqualTo("PARTIAL");
            assertThat(multi.at("/data/RUN-004/aggregatedValue").isMissingNode()
                    || multi.at("/data/RUN-004/aggregatedValue").isNull()).isTrue();
            assertThat(multi.at("/data/RUN-004/partialValue").asDouble()).isCloseTo(180.0, within(1e-6));
            assertThat(toStringList(multi.at("/data/RUN-004/contributingSystems"))).containsExactly(SYS_A);
            // QLT-011: locked back to DECISION_REQUIRED until formal business/data sign-off (Round 2 R5/99-metric audit)
            assertThat(multi.at("/data/QLT-011/coverage").asText()).isEqualTo("SPLIT_ONLY");
            assertThat(multi.at("/data/QLT-011/reason").asText()).isEqualTo("DECISION_REQUIRED");
            assertThat(multi.at("/data/QLT-011/aggregatedValue").isMissingNode()
                    || multi.at("/data/QLT-011/aggregatedValue").isNull()).isTrue();
            assertThat(multi.at("/data/QLT-011/perSystemValues/" + SYS_A + "/value").asDouble()).isCloseTo(0.2, within(1e-6));
            assertThat(multi.at("/data/QLT-011/perSystemValues/" + SYS_B + "/value").asDouble()).isCloseTo(0.5, within(1e-6));
        }

        // 2. Sessions
        String sessionsRaw = getRaw(session, "/api/v1/sessions?systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);
        assertNoSentinelLeak(sessionsRaw);
        JsonNode sessionsJson = objectMapper.readTree(sessionsRaw);
        assertThat(sessionsJson.at("/data/totalElements").asLong()).isEqualTo(2L);

        // 3. Traces
        String tracesRaw = getRaw(session, "/api/v1/traces?systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);
        assertNoSentinelLeak(tracesRaw);
        JsonNode tracesJson = objectMapper.readTree(tracesRaw);
        assertThat(tracesJson.at("/data/totalElements").asLong()).isEqualTo(1L);
        assertThat(tracesJson.at("/data/content/0/traceId").asText()).isEqualTo(traceAB);
        mockMvc.perform(get("/api/v1/traces/" + traceAC).param("systemKeys", SYS_A, SYS_B).session(session))
                .andExpect(status().isNotFound());

        // 4. Logs
        String logsRaw = getRaw(session, "/api/v1/logs?systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);
        assertNoSentinelLeak(logsRaw);
        JsonNode logsJson = objectMapper.readTree(logsRaw);
        assertThat(logsJson.at("/data/totalElements").asLong()).isEqualTo(2L);

        // 5. Insights
        String insightsRaw = getRaw(session, "/api/v1/ai/insights/v2/overview?range=6h&systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);
        assertNoSentinelLeak(insightsRaw);
        JsonNode insightsJson = objectMapper.readTree(insightsRaw);
        assertThat(toStringList(insightsJson.at("/data/appliedSystems"))).containsExactly(SYS_B, SYS_A);

        // 6. Export (JSON & CSV)
        String exportJsonRaw = postJsonRaw(session, "/api/v1/metrics/export?format=json", batchAB);
        String exportCsvRaw = postJsonRaw(session, "/api/v1/metrics/export?format=csv", batchAB);
        assertNoSentinelLeak(exportJsonRaw, exportCsvRaw);
        JsonNode exportJson = objectMapper.readTree(exportJsonRaw);
        assertThat(exportJson.at("/data/REL-016/aggregatedValue").asDouble()).isCloseTo(200.0, within(1e-6));
        assertThat(exportJson.at("/data/QLT-011/coverage").asText()).isEqualTo("SPLIT_ONLY");
        assertThat(exportJson.at("/data/QLT-011/aggregatedValue").isMissingNode()
                || exportJson.at("/data/QLT-011/aggregatedValue").isNull()).isTrue();
        // R7: CSV export carries governed SUMMARY + SYSTEM_BREAKDOWN rows and leaves aggregated_value blank for non-FULL
        assertThat(exportCsvRaw).contains("row_type,system_key,timestamp,coverage,aggregated_value,partial_value");
        assertThat(exportCsvRaw).contains("REL-016,");
        assertThat(exportCsvRaw).contains(",SUMMARY,,,FULL,200.0,");
        assertThat(exportCsvRaw).contains(",SUMMARY,,,PARTIAL,,180.0,");
        assertThat(exportCsvRaw).contains(",SUMMARY,,,SPLIT_ONLY,,,,");
    }

    private static void assertNoSentinelLeak(String... payloads) {
        for (String payload : payloads) {
            assertThat(payload).doesNotContain(SENTINEL_SECRET);
            assertThat(payload).doesNotContain(SYS_C);
            assertThat(payload).doesNotContain("731");
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void ingestCounterFact(String metricId, String systemKey, Instant obsTime, double value) {
        String canonical = metricCatalog.describe(metricId).canonicalName();
        MetricObservation obs = MetricObservation.createRaw(
                        metricId, canonical,
                        obsTime.minusSeconds(60), obsTime, "raw",
                        value, null, null,
                        null, null, null, List.of(), List.of(),
                        Map.of(), MetricInstrument.COUNTER, MetricAggregationTemporality.DELTA,
                        "otlp", MetricDataStatus.FRESH, obsTime)
                .withSystemKey(systemKey);
        sqlMetricQueryAdapter.ingest(obs);
    }

    private void ingestLatencyFact(String metricId, String systemKey, Instant obsTime,
                                   double meanMs, double count, double sumMs) {
        String canonical = metricCatalog.describe(metricId).canonicalName();
        MetricObservation obs = MetricObservation.createRaw(
                        metricId, canonical,
                        obsTime.minusSeconds(60), obsTime, "raw",
                        meanMs, count, sumMs,
                        meanMs, meanMs, meanMs, List.of(), List.of(),
                        Map.of(), MetricInstrument.TIMER, MetricAggregationTemporality.DELTA,
                        "otlp", MetricDataStatus.FRESH, obsTime)
                .withSystemKey(systemKey);
        sqlMetricQueryAdapter.ingest(obs);
    }

    private void ingestRagHitFact(String systemKey, Instant obsTime, double count, double hitSum) {
        MetricObservation obs = MetricObservation.createRaw(
                        RagHitRateProjection.RAW_METRIC_ID, RagHitRateProjection.RAW_CANONICAL_NAME,
                        obsTime.minusSeconds(60), obsTime, "raw",
                        count == 0 ? 0.0 : hitSum / count, count, hitSum,
                        null, null, null, List.of(), List.of(),
                        Map.of("collection", "e06-kb"),
                        MetricInstrument.DISTRIBUTION_SUMMARY, MetricAggregationTemporality.DELTA,
                        "otlp", MetricDataStatus.FRESH, obsTime)
                .withSystemKey(systemKey);
        sqlMetricQueryAdapter.ingest(obs);
    }

    private void upsertCapability(String systemKey, String capabilityCode, String status) {
        capabilityRepository.saveAndFlush(ObsSystemCapability.builder()
                .systemKey(systemKey)
                .capabilityCode(capabilityCode)
                .capabilityVersion("1.0")
                .supportStatus(status)
                .updatedAt(Instant.now())
                .build());
    }

    private void ensureSystem(String key, String name) {
        if (!systemRepository.existsById(key)) {
            ObsSystem sys = new ObsSystem();
            sys.setSystemKey(key);
            sys.setDisplayName(name);
            sys.setStatus("ACTIVE");
            sys.setMappingProfile("default");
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
                            + "VALUES ('session-identity-v1', 'p5-ready', 'COMPLETED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        } else {
            jdbcTemplate.update(
                    "UPDATE obs_migration_state SET state = 'COMPLETED' WHERE migration_key = 'session-identity-v1'");
        }
    }

    private AuthRole createRole(String codePrefix, Set<String> permCodes, Set<String> systemKeys) {
        String code = codePrefix + "_" + SEQ.incrementAndGet();
        AuthRole role = new AuthRole();
        role.setCode(code);
        role.setName(code);
        role.setSystemRole(false);
        Set<AuthPermission> perms = new LinkedHashSet<>();
        for (String permCode : permCodes) {
            permissionRepository.findById(permCode).ifPresent(perms::add);
        }
        role.setPermissions(perms);
        AuthRole saved = roleRepository.saveAndFlush(role);
        for (String sk : systemKeys) {
            roleSystemScopeRepository.saveAndFlush(ObsRoleSystemScope.builder()
                    .roleId(saved.getId()).systemKey(sk).grantedBy("test").createdAt(Instant.now()).build());
        }
        return saved;
    }

    private AuthUser createUser(String usernamePrefix, Set<AuthRole> roles) {
        Instant now = Instant.now();
        String username = usernamePrefix + "-" + SEQ.incrementAndGet();
        return userRepository.saveAndFlush(AuthUser.builder()
                .username(username)
                .displayName(usernamePrefix)
                .passwordHash(passwordEncoder.encode(TEST_PASS))
                .enabled(true)
                .mustChangePassword(false)
                .failedAttempts(0)
                .passwordChangedAt(now)
                .authVersion(1L)
                .createdAt(now)
                .updatedAt(now)
                .roles(new LinkedHashSet<>(roles))
                .build());
    }

    private void legacyGrant(Long userId, String systemKey) {
        userSystemScopeRepository.saveAndFlush(ObsUserSystemScope.builder()
                .userId(userId)
                .systemKey(systemKey)
                .grantedBy("legacy-test")
                .createdAt(Instant.now())
                .build());
    }

    private void saveSession(String systemKey, String producer, String sessionId, Instant ts) {
        Session s = new Session();
        s.setSystemKey(systemKey);
        s.setProducer(producer);
        s.setSessionId(sessionId);
        s.setStartTime(ts);
        s.setEndTime(ts);
        s.setStatus("COMPLETED");
        s.setTurnCount(1);
        sessionRepository.saveAndFlush(s);
    }

    private void saveSpan(String traceId, String spanId, String systemKey, Instant startTime, String opName) {
        SpanEntity span = new SpanEntity();
        span.setTraceId(traceId);
        span.setSpanId(spanId);
        span.setSystemKey(systemKey);
        span.setOperationName(opName);
        span.setServiceName(systemKey + "-svc");
        span.setStartTime(startTime);
        span.setEndTime(startTime.plusMillis(100));
        span.setDurationMs(100L);
        span.setStatusCode("OK");
        span.setAttributes("{\"ai.span.kind\":\"AGENT\"}");
        spanRepository.saveAndFlush(span);
    }

    private void saveLog(String systemKey, String traceId, Instant ts, String level, String message) {
        LogEntity log = new LogEntity();
        log.setSystemKey(systemKey);
        log.setTraceId(traceId);
        log.setTimestamp(ts);
        log.setLevel(level);
        log.setServiceName(systemKey + "-svc");
        log.setMessage(message);
        logRepository.saveAndFlush(log);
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

    private String getRaw(MockHttpSession session, String url) throws Exception {
        MvcResult res = mockMvc.perform(get(url).session(session))
                .andExpect(status().isOk())
                .andReturn();
        return res.getResponse().getContentAsString();
    }

    private JsonNode getJson(MockHttpSession session, String url) throws Exception {
        return objectMapper.readTree(getRaw(session, url));
    }

    private String postJsonRaw(MockHttpSession session, String url, String body) throws Exception {
        MvcResult res = mockMvc.perform(post(url)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .session(session))
                .andExpect(status().isOk())
                .andReturn();
        return res.getResponse().getContentAsString();
    }

    private static List<String> toStringList(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode n : array) {
                out.add(n.asText());
            }
        }
        return out;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
