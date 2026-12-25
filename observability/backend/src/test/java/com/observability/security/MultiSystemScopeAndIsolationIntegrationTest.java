package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.insight.InsightScopeContext;
import com.observability.insight.InsightSnapshot;
import com.observability.insight.InsightSnapshotService;
import com.observability.metrics.CachedMetricQueryService;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.ScopedMetricQueryResults;
import com.observability.model.AlertEvent;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.LogEntity;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.Session;
import com.observability.model.SpanEntity;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.LogRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.MetricsQueryService;
import com.observability.service.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topic 87 Phase P2 Backend acceptance tests covering Cases B01–B10, B12–B15, A14, A15, and E03.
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
class MultiSystemScopeAndIsolationIntegrationTest {

    private static final String BOOTSTRAP_USER = "p2-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BOOTSTRAP_PASS = "P2Admin!" + UUID.randomUUID().toString().substring(0, 12);
    private static final String TEST_PASS = "P2User!" + UUID.randomUUID().toString().substring(0, 12);
    private static final AtomicInteger SEQ = new AtomicInteger();

    private static final String SYS_A = "sys-a";
    private static final String SYS_B = "sys-b";
    private static final String SYS_C = "sys-c";

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:p2-scope-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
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
    @Autowired private SessionRepository sessionRepository;
    @Autowired private SpanRepository spanRepository;
    @Autowired private LogRepository logRepository;
    @Autowired private AlertEventRepository alertEventRepository;
    @Autowired private AccessRevisionService accessRevisionService;
    @Autowired private SettingsService settingsService;
    @Autowired private SystemScopeService systemScopeService;
    @Autowired private InsightSnapshotService insightSnapshotService;
    @Autowired private QueryContextTokenService queryContextTokenService;
    @SpyBean private MetricsQueryService metricsQueryService;

    @BeforeEach
    void setupFixtures() {
        accessRevisionService.setUnavailableForTest(false);
        ensureSystem(SYS_A, "Mobile Bank A");
        ensureSystem(SYS_B, "Credit Card B");
        ensureSystem(SYS_C, "Sentinel C");
        settingsService.updateRollupPolicy(Map.of(SYS_A, true, SYS_B, true, SYS_C, true));
        ensureMigrationReady();
        reset(metricsQueryService);
    }

    @AfterEach
    void cleanup() {
        accessRevisionService.setUnavailableForTest(false);
        settingsService.updateRollupPolicy(Map.of(SYS_A, true, SYS_B, true, SYS_C, true));
        ensureMigrationReady();
        alertEventRepository.deleteAll();
        logRepository.deleteAll();
        spanRepository.deleteAll();
        sessionRepository.deleteAll();
        jdbcTemplate.update("DELETE FROM obs_user_scope_pair");
        jdbcTemplate.update("DELETE FROM obs_user_system_scope");
        jdbcTemplate.update("DELETE FROM obs_role_system_scope");
        jdbcTemplate.update("DELETE FROM auth_user_role WHERE user_id IN (SELECT id FROM auth_user WHERE username <> ?)", BOOTSTRAP_USER);
        jdbcTemplate.update("DELETE FROM auth_user WHERE username <> ?", BOOTSTRAP_USER);
        jdbcTemplate.update("DELETE FROM auth_role_permission WHERE role_id IN (SELECT id FROM auth_role WHERE system_role = FALSE)");
        jdbcTemplate.update("DELETE FROM auth_role WHERE system_role = FALSE");
    }

    // B01 & B02: Default authorized set, single systemKey, multi-system repeated systemKeys deduplicated & sorted
    @Test
    void b01_b02_scopeResolutionAndMetaEchoForAllSingleAndSubset() throws Exception {
        AuthRole role = createRole("B02_READER",
                Set.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ),
                Set.of(SYS_A, SYS_B, SYS_C));
        AuthUser user = createUser("b02-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        // Omitted -> AUTHORIZED_SET [sys-a, sys-b, sys-c]
        JsonNode allResp = getJson(session, "/api/v1/logs");
        assertThat(toStringList(allResp.at("/meta/applied_systems"))).containsExactly(SYS_A, SYS_B, SYS_C);
        assertThat(allResp.at("/meta/scope_kind").asText()).isEqualTo("AUTHORIZED_SET");
        assertThat(allResp.at("/meta/scope_revision").asText()).isNotBlank();
        assertThat(allResp.at("/meta/access_revision").asLong()).isGreaterThanOrEqualTo(1L);
        assertThat(allResp.at("/meta/rollup_revision").asLong()).isGreaterThanOrEqualTo(1L);
        assertThat(allResp.at("/meta/query_revision").asText()).startsWith("a");

        // Single systemKey -> SYSTEM [sys-b]
        JsonNode singleResp = getJson(session, "/api/v1/logs?systemKey=" + SYS_B);
        assertThat(toStringList(singleResp.at("/meta/applied_systems"))).containsExactly(SYS_B);
        assertThat(singleResp.at("/meta/scope_kind").asText()).isEqualTo("SYSTEM");

        // Repeated systemKeys=B&systemKeys=A&systemKeys=A -> SUBSET sorted deduped [sys-a, sys-b]
        JsonNode subsetResp = getJson(session,
                "/api/v1/logs?systemKeys=" + SYS_B + "&systemKeys=" + SYS_A + "&systemKeys=" + SYS_A);
        assertThat(toStringList(subsetResp.at("/meta/applied_systems"))).containsExactly(SYS_A, SYS_B);
        assertThat(subsetResp.at("/meta/scope_kind").asText()).isEqualTo("SUBSET");
    }

    // B03: Rollup exclusion excludes from ALL, allows explicit selection, refuses empty ALL without widening
    @Test
    void b03_rollupExclusionAppliesOnlyToAllAndNeverWidensWhenEmpty() throws Exception {
        AuthRole role = createRole("B03_READER", Set.of(PermissionCodes.OBS_LOG_READ), Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("b03-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        settingsService.updateRollupPolicy(Map.of(SYS_B, false));

        // Omitted -> excludes sys-b
        JsonNode defaultAll = getJson(session, "/api/v1/logs");
        assertThat(toStringList(defaultAll.at("/meta/applied_systems"))).containsExactly(SYS_A);

        // Explicit A+B -> allowed even though B is excluded from rollup
        JsonNode explicitAB = getJson(session, "/api/v1/logs?systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);
        assertThat(toStringList(explicitAB.at("/meta/applied_systems"))).containsExactly(SYS_A, SYS_B);

        // Exclude A as well -> omitted returns 403 NO_SYSTEM_SCOPE (never widens!)
        settingsService.updateRollupPolicy(Map.of(SYS_A, false));
        mockMvc.perform(get("/api/v1/logs").session(session))
                .andExpect(status().isForbidden());

        // Explicit single A still succeeds
        JsonNode explicitA = getJson(session, "/api/v1/logs?systemKey=" + SYS_A);
        assertThat(toStringList(explicitA.at("/meta/applied_systems"))).containsExactly(SYS_A);
    }

    // B04: Dynamic ALL expands when new authorized system is added; explicit subset stays fixed
    @Test
    void b04_dynamicAllPicksUpNewGrantWhileExplicitSubsetStaysFixed() throws Exception {
        AuthRole role = createRole("B04_READER", Set.of(PermissionCodes.OBS_LOG_READ), Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("b04-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        assertThat(toStringList(getJson(session, "/api/v1/logs").at("/meta/applied_systems")))
                .containsExactly(SYS_A, SYS_B);

        // Grant sys-c to the role and bump access revision
        roleSystemScopeRepository.saveAndFlush(ObsRoleSystemScope.builder()
                .roleId(role.getId()).systemKey(SYS_C).grantedBy("test").createdAt(Instant.now()).build());
        accessRevisionService.bumpAccessRevision("test");

        // Dynamic ALL now includes sys-c
        assertThat(toStringList(getJson(session, "/api/v1/logs").at("/meta/applied_systems")))
                .containsExactly(SYS_A, SYS_B, SYS_C);
        // Manual subset A+B remains A+B
        assertThat(toStringList(getJson(session, "/api/v1/logs?systemKeys=" + SYS_A + "&systemKeys=" + SYS_B)
                .at("/meta/applied_systems"))).containsExactly(SYS_A, SYS_B);
    }

    // B05: Mixing unauthorized C into A+B returns 403 with ZERO downstream metrics queries (GET, batch POST, export POST)
    @Test
    void b05_unauthorizedKeyMixedIntoSubsetReturns403WithZeroDownstreamQueries() throws Exception {
        AuthRole role = createRole("B05_READER",
                Set.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ,
                        PermissionCodes.OBS_SESSION_READ, PermissionCodes.OBS_TRACE_READ,
                        PermissionCodes.OBS_ALERT_READ, PermissionCodes.OBS_INSIGHT_READ),
                Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("b05-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        reset(metricsQueryService);

        // GET metrics/query with A+B+C -> 403
        mockMvc.perform(get("/api/v1/metrics/query")
                        .param("metricId", "REL-016")
                        .param("systemKeys", SYS_A, SYS_B, SYS_C)
                        .session(session))
                .andExpect(status().isForbidden());

        // POST metrics/query/batch with A+B+C -> 403
        String batchBody = objectMapper.writeValueAsString(Map.of(
                "metricIds", List.of("REL-016"),
                "systemKeys", List.of(SYS_A, SYS_B, SYS_C),
                "step", "5m"));
        mockMvc.perform(post("/api/v1/metrics/query/batch")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody)
                        .session(session))
                .andExpect(status().isForbidden());

        // POST metrics/export (json & csv) with A+B+C -> 403
        mockMvc.perform(post("/api/v1/metrics/export?format=csv")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody)
                        .session(session))
                .andExpect(status().isForbidden());

        // ZERO downstream business DB/metric queries executed
        verifyNoInteractions(metricsQueryService);

        // Other read endpoints also return 403
        mockMvc.perform(get("/api/v1/sessions").param("systemKeys", SYS_A, SYS_C).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/traces").param("systemKeys", SYS_A, SYS_C).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", SYS_A, SYS_C).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/alerts/events").param("systemKeys", SYS_A, SYS_C).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/ai/insights/v2/overview").param("systemKeys", SYS_A, SYS_C).session(session))
                .andExpect(status().isForbidden());
    }

    // B06: Malformed scope inputs return 400; valid legacy single systemKey still returns 200
    @Test
    void b06_malformedScopeInputsRejectedWith400WhileValidLegacySingleKeySucceeds() throws Exception {
        AuthRole role = createRole("B06_READER",
                Set.of(PermissionCodes.OBS_METRICS_READ, PermissionCodes.OBS_LOG_READ),
                Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("b06-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        // GET malformed cases
        mockMvc.perform(get("/api/v1/logs").param("systemKey", SYS_A).param("systemKeys", SYS_B).session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/logs").param("systemKey", SYS_A, SYS_B).session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", "").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", "   ").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", "null").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", "*").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", "sys-.*").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", "sys-a,sys-b").session(session))
                .andExpect(status().isBadRequest());

        // 51 distinct keys -> 400 SYSTEM_KEYS_LIMIT_EXCEEDED
        String[] fiftyOne = new String[51];
        for (int i = 0; i < 51; i++) {
            fiftyOne[i] = "sys-" + i;
        }
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", fiftyOne).session(session))
                .andExpect(status().isBadRequest());

        // POST malformed JSON cases
        List<String> badPostBodies = List.of(
                "{\"metricIds\":[\"REL-016\"],\"systemKey\":\"sys-a\",\"systemKeys\":[\"sys-b\"]}",
                "{\"metricIds\":[\"REL-016\"],\"systemKeys\":[]}",
                "{\"metricIds\":[\"REL-016\"],\"systemKeys\":null}",
                "{\"metricIds\":[\"REL-016\"],\"systemKey\":null}",
                "{\"metricIds\":[\"REL-016\"],\"systemKey\":\"\"}",
                "{\"metricIds\":[\"REL-016\"],\"systemKeys\":[\"\"]}",
                "{\"metricIds\":[\"REL-016\"],\"systemKeys\":[\"null\"]}",
                "{\"metricIds\":[\"REL-016\"],\"systemKeys\":[123]}",
                "{\"metricIds\":[\"REL-016\"],\"systemKeys\":[{\"nested\":\"sys-a\"}]}",
                "{\"metricIds\":[\"REL-016\"],\"systemKeys\":[\"*\"]}"
        );
        for (String body : badPostBodies) {
            mockMvc.perform(post("/api/v1/metrics/query/batch")
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body)
                            .session(session))
                    .andExpect(status().isBadRequest());
        }

        // Valid legacy single systemKey still returns 200
        mockMvc.perform(get("/api/v1/logs").param("systemKey", SYS_A).session(session))
                .andExpect(status().isOk());
    }

    // B07: Multi-system session pagination tie-break with duplicate sessionIds & identical timestamps; C invisible
    @Test
    void b07_multiSystemSessionPaginationDeterministicTieBreakAndSentinelCInvisible() throws Exception {
        AuthRole role = createRole("B07_READER", Set.of(PermissionCodes.OBS_SESSION_READ), Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("b07-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        Instant sameTs = Instant.parse("2026-12-24T10:00:00Z");
        saveSession(SYS_A, "prod-2", "shared-sid", sameTs);
        saveSession(SYS_A, "prod-1", "shared-sid", sameTs);
        saveSession(SYS_B, "prod-1", "shared-sid", sameTs);
        saveSession(SYS_C, "prod-1", "sentinel-731", sameTs);

        // Page 0 (size 2) and Page 1 (size 2)
        JsonNode p0 = getJson(session, "/api/v1/sessions?page=0&size=2&systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);
        JsonNode p1 = getJson(session, "/api/v1/sessions?page=1&size=2&systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);

        assertThat(p0.at("/data/totalElements").asLong()).isEqualTo(3L);
        assertThat(p1.at("/data/totalElements").asLong()).isEqualTo(3L);

        List<String> keys = new ArrayList<>();
        for (JsonNode item : p0.at("/data/content")) {
            keys.add(item.path("systemKey").asText() + "|" + item.path("producer").asText() + "|" + item.path("sessionId").asText());
        }
        for (JsonNode item : p1.at("/data/content")) {
            keys.add(item.path("systemKey").asText() + "|" + item.path("producer").asText() + "|" + item.path("sessionId").asText());
        }
        // Deterministic order: systemKey ASC, producer ASC, sessionId ASC
        assertThat(keys).containsExactly(
                SYS_A + "|prod-1|shared-sid",
                SYS_A + "|prod-2|shared-sid",
                SYS_B + "|prod-1|shared-sid");
    }

    // B08: Composite triple exact hit, bare ID 409 with authorized candidates only, partial identity 400
    @Test
    void b08_sessionCompositeIdentityAmbiguityAndPartial400() throws Exception {
        AuthRole role = createRole("B08_READER", Set.of(PermissionCodes.OBS_SESSION_READ), Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("b08-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        Instant ts = Instant.parse("2026-12-24T10:01:00Z");
        saveSession(SYS_A, "prod-a1", "dup-sid", ts);
        saveSession(SYS_A, "prod-a2", "dup-sid", ts);
        saveSession(SYS_B, "prod-b1", "dup-sid", ts);
        saveSession(SYS_C, "prod-c1", "dup-sid", ts);

        // Exact composite triple hits B
        JsonNode exact = getJson(session, "/api/v1/sessions/dup-sid?systemKey=" + SYS_B + "&producer=prod-b1");
        assertThat(exact.at("/data/systemKey").asText()).isEqualTo(SYS_B);
        assertThat(exact.at("/data/producer").asText()).isEqualTo("prod-b1");

        // Bare ID returns 409 AMBIGUOUS_SESSION_ID with ONLY authorized candidates (A1, A2, B1 — never C!)
        MvcResult conflictResult = mockMvc.perform(get("/api/v1/sessions/dup-sid").session(session))
                .andExpect(status().isConflict())
                .andReturn();
        JsonNode conflictJson = objectMapper.readTree(conflictResult.getResponse().getContentAsString());
        assertThat(conflictJson.path("code").asText()).isEqualTo("AMBIGUOUS_SESSION_ID");
        assertThat(conflictJson.at("/data/totalElements").asLong()).isEqualTo(3L);
        List<String> candidateSystems = new ArrayList<>();
        for (JsonNode c : conflictJson.at("/data/candidates")) {
            candidateSystems.add(c.path("systemKey").asText());
        }
        assertThat(candidateSystems).containsExactly(SYS_A, SYS_A, SYS_B);
        assertThat(candidateSystems).doesNotContain(SYS_C);

        // Partial identity (systemKey without producer, or producer without systemKey) -> 400
        mockMvc.perform(get("/api/v1/sessions/dup-sid?systemKey=" + SYS_A).session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/sessions/dup-sid?producer=prod-a1").session(session))
                .andExpect(status().isBadRequest());

        // B10: Cross-object navigation to C returns indistinguishable 404
        mockMvc.perform(get("/api/v1/sessions/dup-sid?systemKey=" + SYS_C + "&producer=prod-c1").session(session))
                .andExpect(status().isNotFound());
    }

    // B09 & B10: Cross-system Trace T1 (A+B) and T2 (A+C) all-or-nothing in list, total count, and detail
    @Test
    void b09_b10_crossSystemTraceOwnershipInListCountAndDetail() throws Exception {
        AuthRole role = createRole("B09_READER", Set.of(PermissionCodes.OBS_TRACE_READ), Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("b09-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        String traceAB = "11111111111111111111111111111111";
        String traceAC = "22222222222222222222222222222222";
        Instant t0 = Instant.parse("2026-12-24T10:00:00Z");

        saveSpan(traceAB, "span-ab-1", SYS_A, t0);
        saveSpan(traceAB, "span-ab-2", SYS_B, t0.plusSeconds(1));
        saveSpan(traceAC, "span-ac-1", SYS_A, t0.plusSeconds(2));
        saveSpan(traceAC, "span-ac-2", SYS_C, t0.plusSeconds(3));

        // Selecting ONLY A: neither T1(A+B) nor T2(A+C) is visible; totalElements == 0!
        JsonNode onlyA = getJson(session, "/api/v1/traces?systemKey=" + SYS_A);
        assertThat(onlyA.at("/data/totalElements").asInt()).isEqualTo(0);
        assertThat(onlyA.at("/data/content")).isEmpty();
        mockMvc.perform(get("/api/v1/traces/" + traceAB).param("systemKey", SYS_A).session(session))
                .andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store"));

        // Selecting A+B: T1(A+B) IS visible, T2(A+C) is STILL excluded from list and totalElements!
        JsonNode ab = getJson(session, "/api/v1/traces?systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);
        assertThat(ab.at("/data/totalElements").asInt()).isEqualTo(1);
        assertThat(ab.at("/data/content/0/traceId").asText()).isEqualTo(traceAB);

        // Detail for T1 with A+B succeeds; detail for T2 returns indistinguishable 404 + no-store
        mockMvc.perform(get("/api/v1/traces/" + traceAB).param("systemKeys", SYS_A, SYS_B).session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/traces/" + traceAC).param("systemKeys", SYS_A, SYS_B).session(session))
                .andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    // B12, B13, B14, E03: Cache isolation by revision/scope, contaminated point rejection, query context token, E03 fail-closed
    @Test
    @SuppressWarnings("unchecked")
    void b12_b13_b14_e03_cacheIsolationContaminationGuardAndRevisionFailClosed() {
        Instant t0 = Instant.parse("2026-12-24T10:00:00Z");
        Instant t1 = Instant.parse("2026-12-24T10:05:00Z");

        // B14: Unscoped point (missing systemKey) -> UNAVAILABLE CONTAMINATED_SYSTEM_SCOPE
        MetricQuery scopedQuery = new MetricQuery("REL-016", "obs_requests_total", t0, t1, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B));
        MetricPoint unscopedPoint = new MetricPoint(t1, 42.0, null, null, null, null, null, Map.of(), null);
        MetricQueryResult unscopedResult = new MetricQueryResult("REL-016", "obs_requests_total", "5m",
                List.of(unscopedPoint), MetricDataStatus.FRESH, t1, 0, "sql");
        MetricQueryResult verifiedUnscoped = ScopedMetricQueryResults.verifyPointsWithinScope(scopedQuery, unscopedResult);
        assertThat(verifiedUnscoped.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(verifiedUnscoped.source()).isEqualTo(ScopedMetricQueryResults.CONTAMINATED_SYSTEM_SCOPE_SOURCE);
        assertThat(verifiedUnscoped.points()).isEmpty();

        // B14: Foreign system C mixed into A+B result -> UNAVAILABLE CONTAMINATED_SYSTEM_SCOPE
        MetricPoint pointA = new MetricPoint(t1, 10.0, null, null, null, null, null, Map.of("system_key", SYS_A), SYS_A);
        MetricPoint pointC = new MetricPoint(t1, 731.0, null, null, null, null, null, Map.of("system_key", SYS_C), SYS_C);
        MetricQueryResult pollutedResult = new MetricQueryResult("REL-016", "obs_requests_total", "5m",
                List.of(pointA, pointC), MetricDataStatus.FRESH, t1, 0, "sql");
        MetricQueryResult verifiedPolluted = ScopedMetricQueryResults.verifyPointsWithinScope(scopedQuery, pollutedResult);
        assertThat(verifiedPolluted.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(verifiedPolluted.source()).isEqualTo(ScopedMetricQueryResults.CONTAMINATED_SYSTEM_SCOPE_SOURCE);

        // B12/B13/E03: CachedMetricQueryService isolates by scope/revision and fails closed when AccessRevisionService is down
        Map<String, String> fakeRedis = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenAnswer(inv -> fakeRedis.get(inv.getArgument(0)));
        Mockito.doAnswer(inv -> {
            fakeRedis.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));

        org.springframework.beans.factory.ObjectProvider<com.observability.metrics.BackendMetricCatalog> catalogProvider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(catalogProvider.getIfAvailable(any())).thenReturn(new com.observability.metrics.BackendMetricCatalog());
        CachedMetricQueryService cacheService = new CachedMetricQueryService(
                redisTemplate, objectMapper, new com.observability.redis.ObservabilityRedisKeys("test-p2"),
                catalogProvider,
                Duration.ofMinutes(5), Duration.ofMinutes(10), Duration.ofSeconds(30),
                Duration.ofSeconds(2), 262144);
        cacheService.setAccessRevisionService(accessRevisionService);

        MetricQuery rev1QueryAB = scopedQuery.withScopeMetadata(PermissionCodes.OBS_METRICS_READ, "SUBSET", 1L, 1L, "v1");
        MetricQuery rev2QueryAB = scopedQuery.withScopeMetadata(PermissionCodes.OBS_METRICS_READ, "SUBSET", 2L, 1L, "v1");
        MetricQuery rev1QueryB = new MetricQuery("REL-016", "obs_requests_total", t0, t1, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_B))
                .withSystemKey(SYS_B)
                .withScopeMetadata(PermissionCodes.OBS_METRICS_READ, "SYSTEM", 1L, 1L, "v1");

        AtomicInteger sourceCalls = new AtomicInteger();
        MetricQueryResult freshA = new MetricQueryResult("REL-016", "obs_requests_total", "5m",
                List.of(pointA), MetricDataStatus.FRESH, Instant.now(), 0, "sql");
        MetricPoint pointB = new MetricPoint(t1, 20.0, null, null, null, null, null, Map.of("system_key", SYS_B), SYS_B);
        MetricQueryResult freshB = new MetricQueryResult("REL-016", "obs_requests_total", "5m",
                List.of(pointB), MetricDataStatus.FRESH, Instant.now(), 0, "sql");

        // Warm cache for A+B rev1
        cacheService.query(rev1QueryAB, () -> { sourceCalls.incrementAndGet(); return freshA; });
        assertThat(sourceCalls.get()).isEqualTo(1);
        // Same query hits cache
        cacheService.query(rev1QueryAB, () -> { sourceCalls.incrementAndGet(); return freshA; });
        assertThat(sourceCalls.get()).isEqualTo(1);
        // Different revision (rev2) misses cache (B12)
        cacheService.query(rev2QueryAB, () -> { sourceCalls.incrementAndGet(); return freshA; });
        assertThat(sourceCalls.get()).isEqualTo(2);
        // Different scope (B only) misses cache (B13)
        MetricQueryResult bHit = cacheService.query(rev1QueryB, () -> { sourceCalls.incrementAndGet(); return freshB; });
        assertThat(sourceCalls.get()).isEqualTo(3);
        assertThat(bHit.points()).allMatch(p -> SYS_B.equals(p.systemKey()));

        // E03: When accessRevisionService is unavailable, cache read FAILS CLOSED without returning cached data
        accessRevisionService.setUnavailableForTest(true);
        assertThatThrownBy(() -> cacheService.query(rev1QueryAB, () -> freshA))
                .isInstanceOf(AccessDeniedException.class);
        accessRevisionService.setUnavailableForTest(false);

        // QueryContextTokenService: server-bound token verification
        AuthRole role = createRole("QCTX_READER", Set.of(PermissionCodes.OBS_TRACE_READ), Set.of(SYS_A, SYS_B));
        AuthUser u1 = createUser("qctx-u1", Set.of(role));
        AuthUser u2 = createUser("qctx-u2", Set.of(role));
        CurrentUserPrincipal p1 = CurrentUserPrincipal.from(u1);
        CurrentUserPrincipal p2 = CurrentUserPrincipal.from(u2);
        SystemQueryScope scope = systemScopeService.resolveScope(
                SystemScopeRequestParser.ParsedScopeRequest.subset(List.of(SYS_A, SYS_B)),
                PermissionCodes.OBS_TRACE_READ, p1, null);
        String token = queryContextTokenService.issue(p1, scope);
        assertThat(queryContextTokenService.verify(token, p1, scope.accessRevision(), SYS_A).appliedSystems())
                .containsExactly(SYS_A, SYS_B);
        // Wrong user, wrong revision, wrong target system, or tampered signature all fail closed
        assertThatThrownBy(() -> queryContextTokenService.verify(token, p2, scope.accessRevision(), SYS_A))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> queryContextTokenService.verify(token, p1, scope.accessRevision() + 1, SYS_A))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> queryContextTokenService.verify(token, p1, scope.accessRevision(), SYS_C))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> queryContextTokenService.verify(token + "tampered", p1, scope.accessRevision(), SYS_A))
                .isInstanceOf(AccessDeniedException.class);
    }

    // B15: Insight snapshots are isolated across scopes and accessRevision bumps
    @Test
    void b15_insightSnapshotsIsolatedAcrossScopesAndRevisions() throws Exception {
        AuthRole role = createRole("B15_READER", Set.of(PermissionCodes.OBS_INSIGHT_READ), Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("b15-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        JsonNode overviewA = getJson(session, "/api/v1/ai/insights/v2/overview?range=6h&systemKey=" + SYS_A);
        JsonNode overviewAB = getJson(session, "/api/v1/ai/insights/v2/overview?range=6h&systemKeys=" + SYS_A + "&systemKeys=" + SYS_B);

        String snapA = overviewA.at("/data/snapshotId").asText();
        String snapAB = overviewAB.at("/data/snapshotId").asText();
        assertThat(toStringList(overviewA.at("/data/appliedSystems"))).containsExactly(SYS_A);
        assertThat(toStringList(overviewAB.at("/data/appliedSystems"))).containsExactly(SYS_A, SYS_B);
        assertThat(snapA).isNotEqualTo(snapAB);
        assertThat(overviewAB.at("/data/scopeKind").asText()).isEqualTo("SUBSET");
        assertThat(overviewAB.at("/data/queryRevision").asText()).startsWith("a");

        // Trying to open A+B snapshot under A-only scope returns 404 (object not found)
        JsonNode crossTab = getJson(session,
                "/api/v1/ai/insights/v2/tabs/diagnosis?range=6h&systemKey=" + SYS_A + "&snapshotId=" + snapAB);
        assertThat(crossTab.path("code").asInt()).isEqualTo(404);
    }

    // A14: Migration gate blocks multi-system queries while single-system remains allowed
    @Test
    void a14_migrationGateBlocksMultiSystemWhenNotCompleted() throws Exception {
        AuthRole role = createRole("A14_READER", Set.of(PermissionCodes.OBS_LOG_READ), Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("a14-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        // Set migration checkpoint to IN_PROGRESS
        jdbcTemplate.update("UPDATE obs_migration_state SET state = 'IN_PROGRESS' WHERE migration_key = 'session-identity-v1'");

        // Multi-system blocked -> 403
        mockMvc.perform(get("/api/v1/logs").param("systemKeys", SYS_A, SYS_B).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/logs").session(session))
                .andExpect(status().isForbidden());

        // Single-system still allowed -> 200
        mockMvc.perform(get("/api/v1/logs").param("systemKey", SYS_A).session(session))
                .andExpect(status().isOk());
    }

    // A15 & E03 HTTP: Revocation takes effect immediately without notification; unavailable revision fails closed
    @Test
    void a15_e03_revocationImmediateAndRevisionUnavailableReturns403() throws Exception {
        AuthRole role = createRole("A15_READER", Set.of(PermissionCodes.OBS_LOG_READ), Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("a15-user", Set.of(role));
        MockHttpSession session = login(user.getUsername(), TEST_PASS);

        // Initially B is readable
        mockMvc.perform(get("/api/v1/logs").param("systemKey", SYS_B).session(session))
                .andExpect(status().isOk());

        // Revoke B directly in DB + bump revision (simulating lost notification across instances)
        jdbcTemplate.update("DELETE FROM obs_role_system_scope WHERE role_id = ? AND system_key = ?", role.getId(), SYS_B);
        accessRevisionService.bumpAccessRevision("admin");

        // Subsequent query for B immediately rejected with 403
        mockMvc.perform(get("/api/v1/logs").param("systemKey", SYS_B).session(session))
                .andExpect(status().isForbidden());

        // E03: When accessRevisionService is unavailable, even A is rejected with 403
        accessRevisionService.setUnavailableForTest(true);
        mockMvc.perform(get("/api/v1/logs").param("systemKey", SYS_A).session(session))
                .andExpect(status().isForbidden());
    }

    // ---- Helpers ----

    private JsonNode getJson(MockHttpSession session, String url) throws Exception {
        MvcResult res = mockMvc.perform(get(url).session(session))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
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
                            + "VALUES ('session-identity-v1', 'p2-ready', 'COMPLETED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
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

    private void saveSpan(String traceId, String spanId, String systemKey, Instant startTime) {
        SpanEntity span = new SpanEntity();
        span.setTraceId(traceId);
        span.setSpanId(spanId);
        span.setSystemKey(systemKey);
        span.setOperationName("L0-DomainRouter");
        span.setServiceName(systemKey + "-svc");
        span.setStartTime(startTime);
        span.setEndTime(startTime.plusMillis(100));
        span.setDurationMs(100L);
        span.setStatusCode("OK");
        span.setAttributes("{\"ai.span.kind\":\"AGENT\"}");
        spanRepository.saveAndFlush(span);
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
}
