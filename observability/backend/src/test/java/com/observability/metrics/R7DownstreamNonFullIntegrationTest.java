package com.observability.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.RoleAdminService;
import com.observability.security.dto.RoleCreateRequest;
import com.observability.security.dto.RoleResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topic 87 Round 2 R7 & real HTTP 403 verification:
 * Drives FULL, PARTIAL, SPLIT_ONLY, WAITING_EXTERNAL, and NO_DATA through
 * /metrics/query, /metrics/query/batch, /metrics/export (json & csv), and /ai/insights/v2/overview,
 * plus verifies real HTTP 403 when an unauthorized sentinel system is mixed into multi-system metric queries.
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
class R7DownstreamNonFullIntegrationTest {

    private static final String BOOTSTRAP_USER = "r7-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BOOTSTRAP_PASS = "R7Admin!" + UUID.randomUUID().toString().substring(0, 12);
    private static final String TEST_PASS = "R7User!" + UUID.randomUUID().toString().substring(0, 12);
    private static final AtomicInteger SEQ = new AtomicInteger();

    private static final String SYS_A = "sys-a";
    private static final String SYS_B = "sys-b";
    private static final String SYS_C = "sys-c";

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:r7-downstream-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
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
    @Autowired private RoleAdminService roleAdminService;
    @Autowired private BackendMetricCatalog metricCatalog;
    @Autowired private SqlMetricQueryAdapter sqlMetricQueryAdapter;
    @Autowired private com.observability.repository.MetricFactRepository metricFactRepository;

    private CurrentUserPrincipal superPrincipal;
    private MockHttpSession userSession;

    @BeforeEach
    void setup() throws Exception {
        ensureSystem(SYS_A, "System A");
        ensureSystem(SYS_B, "System B");
        ensureSystem(SYS_C, "Sentinel C");
        ensureMigrationReady();

        AuthUser superAdmin = userRepository.findByUsername(BOOTSTRAP_USER).orElseThrow();
        superAdmin.setMustChangePassword(false);
        superAdmin = userRepository.saveAndFlush(superAdmin);
        superPrincipal = CurrentUserPrincipal.from(superAdmin);

        AuthRole roleAB = createCustomRole("R7_AB_" + SEQ.incrementAndGet(),
                Set.of(
                        PermissionCodes.OBS_DASHBOARD_READ,
                        PermissionCodes.OBS_METRICS_READ,
                        PermissionCodes.OBS_INSIGHT_READ),
                Set.of(SYS_A, SYS_B));
        AuthUser user = createUser("r7-user-" + SEQ.incrementAndGet(), Set.of(roleAB));
        userSession = login(user.getUsername(), TEST_PASS);
    }

    @AfterEach
    void cleanup() {
        metricFactRepository.deleteAll();
        jdbcTemplate.update("DELETE FROM obs_role_system_scope");
        jdbcTemplate.update("DELETE FROM auth_user_role WHERE user_id IN (SELECT id FROM auth_user WHERE username <> ?)", BOOTSTRAP_USER);
        jdbcTemplate.update("DELETE FROM auth_user WHERE username <> ?", BOOTSTRAP_USER);
        jdbcTemplate.update("DELETE FROM auth_role_permission WHERE role_id IN (SELECT id FROM auth_role WHERE system_role = FALSE)");
        jdbcTemplate.update("DELETE FROM auth_role WHERE system_role = FALSE");
    }

    @Test
    void r7_nonFullCoverageBlockedInThresholdsInsightsAndGovernedCsvAndRealHttp403() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        Instant obsTime = now.minusSeconds(120);
        Instant from = now.minusSeconds(1800);
        Instant to = now;

        // 1. FULL: REL-016 on A=120, B=80 -> 200.0
        ingestCounter("REL-016", SYS_A, obsTime, 120.0);
        ingestCounter("REL-016", SYS_B, obsTime, 80.0);
        // 2. PARTIAL: RUN-004 (TTFT) only on A=8000ms (above risk threshold!), B has NO_DATA -> thresholdStatus MUST be UNKNOWN!
        ingestLatency("RUN-004", SYS_A, obsTime, 8000.0, 5L, 40000.0, 8000.0, 9000.0, 9500.0);
        // 3. SPLIT_ONLY: QLT-011 (DECISION_REQUIRED) via real RagHitRateProjection: A=2/10 (0.2), B=1/2 (0.5)
        ingestRagHit(SYS_A, obsTime, 10.0, 2.0);
        ingestRagHit(SYS_B, obsTime, 2.0, 1.0);
        // 4. WAITING_EXTERNAL: GOV-001 (no facts, catalog WAITING_EXTERNAL)
        // 5. NO_DATA: AGT-016 (no facts ingested)

        // Single query endpoint checks thresholds & governed fields
        JsonNode rel016Q = getJson(userSession,
                "/api/v1/metrics/query?metricId=REL-016&from=" + from + "&to=" + to
                        + "&window=5m&systemKeys=" + SYS_A + "&systemKeys=" + SYS_B).path("data");
        assertThat(rel016Q.path("coverage").asText()).isEqualTo("FULL");
        assertThat(rel016Q.path("aggregatedValue").asDouble()).isCloseTo(200.0, within(1e-6));

        JsonNode run004Q = getJson(userSession,
                "/api/v1/metrics/query?metricId=RUN-004&from=" + from + "&to=" + to
                        + "&window=5m&systemKeys=" + SYS_A + "&systemKeys=" + SYS_B).path("data");
        assertThat(run004Q.path("coverage").asText()).isEqualTo("PARTIAL");
        assertThat(run004Q.path("aggregatedValue").isMissingNode()
                || run004Q.path("aggregatedValue").isNull()).isTrue();
        assertThat(run004Q.path("partialValue").asDouble()).isCloseTo(8000.0, within(1e-6));
        assertThat(run004Q.path("thresholdStatus").asText()).isEqualTo("UNKNOWN");

        JsonNode qlt011Q = getJson(userSession,
                "/api/v1/metrics/query?metricId=QLT-011&from=" + from + "&to=" + to
                        + "&window=5m&systemKeys=" + SYS_A + "&systemKeys=" + SYS_B).path("data");
        assertThat(qlt011Q.path("coverage").asText()).isEqualTo("SPLIT_ONLY");
        assertThat(qlt011Q.path("aggregatedValue").isMissingNode()
                || qlt011Q.path("aggregatedValue").isNull()).isTrue();
        assertThat(qlt011Q.path("thresholdStatus").asText()).isEqualTo("UNKNOWN");

        // Batch & Export JSON & Export CSV consistency across all 5 states
        Map<String, Object> batchBody = Map.of(
                "metricIds", List.of("REL-016", "RUN-004", "QLT-011", "GOV-001", "AGT-016"),
                "from", from.toString(),
                "to", to.toString(),
                "step", "5m",
                "systemKeys", List.of(SYS_A, SYS_B));

        JsonNode batchData = postJson(userSession, "/api/v1/metrics/query/batch", batchBody).path("data");
        JsonNode exportJsonData = postJson(userSession, "/api/v1/metrics/export?format=json", batchBody).path("data");
        String exportCsv = postRaw(userSession, "/api/v1/metrics/export?format=csv", batchBody);

        for (String mid : List.of("REL-016", "RUN-004", "QLT-011", "GOV-001", "AGT-016")) {
            assertThat(exportJsonData.path(mid).path("coverage").asText())
                    .as("batch vs export coverage for %s", mid)
                    .isEqualTo(batchData.path(mid).path("coverage").asText());
            assertThat(exportJsonData.path(mid).path("thresholdStatus").asText())
                    .as("batch vs export thresholdStatus for %s", mid)
                    .isEqualTo(batchData.path(mid).path("thresholdStatus").asText());
        }
        assertThat(batchData.path("GOV-001").path("coverage").asText()).isEqualTo("WAITING");
        assertThat(batchData.path("GOV-001").path("thresholdStatus").asText()).isEqualTo("UNKNOWN");
        assertThat(batchData.path("AGT-016").path("coverage").asText()).isEqualTo("NO_DATA");
        assertThat(batchData.path("AGT-016").path("thresholdStatus").asText()).isEqualTo("UNKNOWN");

        // Governed CSV assertions: SUMMARY rows never populate aggregated_value for non-FULL
        assertThat(exportCsv).contains("metric_id,canonical_name,row_type,system_key,timestamp,coverage,aggregated_value,partial_value,value,contributing_systems,reason,rule_version,status");
        assertThat(exportCsv).contains("REL-016,").contains(",SUMMARY,,,FULL,200.0,");
        assertThat(exportCsv).contains("RUN-004,").contains(",SUMMARY,,,PARTIAL,,8000.0,,sys-a,MISSING_SAMPLES,");
        assertThat(exportCsv).contains("QLT-011,").contains(",SUMMARY,,,SPLIT_ONLY,,,,sys-a;sys-b,DECISION_REQUIRED,");
        assertThat(exportCsv).contains("GOV-001,").contains(",SUMMARY,,,WAITING,,,,,WAITING_EXTERNAL,");
        assertThat(exportCsv).contains("AGT-016,").contains(",SUMMARY,,,NO_DATA,,,,,MISSING_SAMPLES,");
        assertThat(exportCsv).contains("SYSTEM_BREAKDOWN,sys-a");

        // Insights overview: RUN-004 (PARTIAL) & QLT-011 (SPLIT_ONLY) MUST NOT produce DEFINED verdicts or RISK findings!
        JsonNode insightsOverview = getJson(userSession,
                "/api/v1/ai/insights/v2/overview?range=6h&systemKeys=" + SYS_A + "&systemKeys=" + SYS_B).path("data");
        JsonNode findings = insightsOverview.path("findings");
        for (JsonNode f : findings) {
            assertThat(f.path("metricId").asText()).isNotIn("RUN-004", "QLT-011");
        }

        // Real HTTP 403 checks across representative metrics when unauthorized sentinel sys-c is mixed in
        for (String mid : List.of("REL-016", "RUN-002", "RUN-004", "REL-001", "QLT-011", "USG-001", "BUS-018")) {
            mockMvc.perform(get("/api/v1/metrics/query")
                            .param("metricId", mid)
                            .param("from", from.toString())
                            .param("to", to.toString())
                            .param("window", "5m")
                            .param("systemKeys", SYS_A, SYS_C)
                            .session(userSession))
                    .andExpect(status().isForbidden());
        }
    }

    private void ingestCounter(String metricId, String systemKey, Instant obsTime, double value) {
        String canonical = metricCatalog.describe(metricId).canonicalName();
        MetricObservation obs = MetricObservation.createRaw(
                        metricId, canonical, obsTime.minusSeconds(60), obsTime, "raw",
                        value, null, null, null, null, null, List.of(), List.of(),
                        Map.of(), MetricInstrument.COUNTER, MetricAggregationTemporality.DELTA,
                        "otlp", MetricDataStatus.FRESH, obsTime)
                .withSystemKey(systemKey);
        sqlMetricQueryAdapter.ingest(obs);
    }

    private void ingestLatency(String metricId, String systemKey, Instant obsTime,
                               double mean, long count, double sum, double p50, double p95, double p99) {
        String canonical = metricCatalog.describe(metricId).canonicalName();
        MetricObservation obs = MetricObservation.createRaw(
                        metricId, canonical, obsTime.minusSeconds(60), obsTime, "raw",
                        mean, (double) count, sum, p50, p95, p99, List.of(), List.of(),
                        Map.of(), MetricInstrument.TIMER, MetricAggregationTemporality.DELTA,
                        "otlp", MetricDataStatus.FRESH, obsTime)
                .withSystemKey(systemKey);
        sqlMetricQueryAdapter.ingest(obs);
    }

    private void ingestRagHit(String systemKey, Instant obsTime, double count, double hitSum) {
        MetricObservation obs = MetricObservation.createRaw(
                        RagHitRateProjection.RAW_METRIC_ID, RagHitRateProjection.RAW_CANONICAL_NAME,
                        obsTime.minusSeconds(60), obsTime, "raw",
                        count == 0 ? 0.0 : hitSum / count, count, hitSum,
                        null, null, null, List.of(), List.of(),
                        Map.of("collection", "r7-kb"),
                        MetricInstrument.DISTRIBUTION_SUMMARY, MetricAggregationTemporality.DELTA,
                        "otlp", MetricDataStatus.FRESH, obsTime)
                .withSystemKey(systemKey);
        sqlMetricQueryAdapter.ingest(obs);
    }

    private JsonNode getJson(MockHttpSession session, String url) throws Exception {
        MvcResult res = mockMvc.perform(get(url).session(session))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private JsonNode postJson(MockHttpSession session, String url, Object body) throws Exception {
        return objectMapper.readTree(postRaw(session, url, body));
    }

    private String postRaw(MockHttpSession session, String url, Object body) throws Exception {
        MvcResult res = mockMvc.perform(post(url)
                        .session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn();
        return res.getResponse().getContentAsString();
    }

    private void ensureSystem(String key, String displayName) {
        if (systemRepository.findById(key).isEmpty()) {
            ObsSystem sys = new ObsSystem();
            sys.setSystemKey(key);
            sys.setDisplayName(displayName);
            sys.setStatus("ACTIVE");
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

    private MockHttpSession login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .param("username", username)
                        .param("password", password))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }
}
