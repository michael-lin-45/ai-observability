package com.observability.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.display.DashboardTemplateDtos;
import com.observability.display.DashboardTemplateService;
import com.observability.ingest.CanonicalJson;
import com.observability.ingest.GraphTopology;
import com.observability.ingest.GraphTopologyRepository;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.InsightFindingAudit;
import com.observability.model.Session;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.InsightFindingAuditRepository;
import com.observability.repository.SessionRepository;
import com.observability.security.dto.RoleAccessCommitRequest;
import com.observability.security.dto.RoleAccessPreviewRequest;
import com.observability.security.dto.RoleAccessPreviewResponse;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topic 87 Round 2 R3 verification: every read/write entrypoint narrows strictly to the
 * current operation's paired system scope (never leaking via cross-operation union).
 *
 * Fixture actor holds:
 * - Role A (sys-a ONLY): OBS_TRACE_READ, OBS_DASHBOARD_READ, OBS_INSIGHT_READ, OBS_INSIGHT_ACTION,
 *   OBS_ALERT_WRITE, OBS_ADMIN_DIAGNOSTICS, OBS_SETTINGS_READ
 * - Role B (sys-b ONLY): OBS_METRICS_READ
 * - Sentinel sys-c: NO grants on any permission.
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
class R3OperationScopedEntrypointsIntegrationTest {

    private static final String BOOTSTRAP_USER = "r3-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BOOTSTRAP_PASS = "R3Admin!" + UUID.randomUUID().toString().substring(0, 12);
    private static final String TEST_PASS = "R3User!" + UUID.randomUUID().toString().substring(0, 12);
    private static final AtomicInteger SEQ = new AtomicInteger();

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:r3-scope-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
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
    @Autowired private RoleAccessService roleAccessService;
    @Autowired private DashboardTemplateService templateService;
    @Autowired private GraphTopologyRepository graphTopologyRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private InsightFindingAuditRepository insightAuditRepository;

    private CurrentUserPrincipal superPrincipal;
    private AuthRole roleA;
    private AuthRole roleB;
    private AuthUser actorUser;
    private MockHttpSession actorSession;

    @BeforeEach
    void setup() throws Exception {
        ensureSystem("sys-a", "System A");
        ensureSystem("sys-b", "System B");
        ensureSystem("sys-c", "Sentinel C");
        ensureMigrationReady();

        AuthUser superAdmin = userRepository.findByUsername(BOOTSTRAP_USER).orElseThrow();
        superAdmin.setMustChangePassword(false);
        superAdmin = userRepository.saveAndFlush(superAdmin);
        superPrincipal = CurrentUserPrincipal.from(superAdmin);

        roleA = createCustomRole("R3_ROLE_A_" + SEQ.incrementAndGet(),
                Set.of(
                        PermissionCodes.OBS_TRACE_READ,
                        PermissionCodes.OBS_DASHBOARD_READ,
                        PermissionCodes.OBS_INSIGHT_READ,
                        PermissionCodes.OBS_INSIGHT_ACTION,
                        PermissionCodes.OBS_ALERT_WRITE,
                        PermissionCodes.OBS_ADMIN_DIAGNOSTICS,
                        PermissionCodes.OBS_SETTINGS_READ),
                Set.of("sys-a"));
        roleB = createCustomRole("R3_ROLE_B_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_METRICS_READ),
                Set.of("sys-b"));
        actorUser = createUser("r3-actor-" + SEQ.incrementAndGet(), Set.of(roleA, roleB));
        actorSession = login(actorUser.getUsername(), TEST_PASS);

        // Seed capabilities for sys-a, sys-b, sys-c with sensitive evidenceRef
        for (String key : List.of("sys-a", "sys-b", "sys-c")) {
            templateService.upsertSystemCapabilities(superPrincipal, key,
                    new DashboardTemplateDtos.UpsertSystemCapabilitiesRequest(List.of(
                            new DashboardTemplateDtos.SystemCapabilityItem(
                                    "CAP_CORE", "1.0", "SUPPORTED", "internal-secret-ref-" + key, null, null))),
                    null);
        }
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM obs_system_capability");
        graphTopologyRepository.deleteAll();
        insightAuditRepository.deleteAll();
        sessionRepository.deleteAll();
        jdbcTemplate.update("DELETE FROM obs_role_system_scope");
        jdbcTemplate.update("DELETE FROM obs_access_preview");
        jdbcTemplate.update("DELETE FROM obs_access_idempotency");
        jdbcTemplate.update("DELETE FROM auth_user_role WHERE user_id IN (SELECT id FROM auth_user WHERE username <> ?)", BOOTSTRAP_USER);
        jdbcTemplate.update("DELETE FROM auth_user WHERE username <> ?", BOOTSTRAP_USER);
        jdbcTemplate.update("DELETE FROM auth_role_permission WHERE role_id IN (SELECT id FROM auth_role WHERE system_role = FALSE)");
        jdbcTemplate.update("DELETE FROM auth_role WHERE system_role = FALSE");
    }

    @Test
    void r3_systemCapabilitiesScopedAndEvidenceRedactedAndRevocationImmediate() throws Exception {
        // 1. Omitted systemKey: returns ONLY sys-a (never sys-b or sys-c), and redacts evidenceRef
        MvcResult listRes = mockMvc.perform(get("/api/v1/system-capabilities").session(actorSession))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode items = objectMapper.readTree(listRes.getResponse().getContentAsString()).path("data");
        assertThat(items.isArray()).isTrue();
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).path("systemKey").asText()).isEqualTo("sys-a");
        assertThat(items.get(0).path("evidenceRef").isNull()).isTrue();

        // 2. Explicit sys-a succeeds (still redacted)
        MvcResult singleRes = mockMvc.perform(get("/api/v1/system-capabilities?systemKey=sys-a").session(actorSession))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readTree(singleRes.getResponse().getContentAsString()).path("data").size()).isEqualTo(1);

        // 3. Explicit sys-b (metrics-only) and sys-c (sentinel) -> 403 Forbidden
        mockMvc.perform(get("/api/v1/system-capabilities?systemKey=sys-b").session(actorSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/system-capabilities?systemKey=sys-c").session(actorSession))
                .andExpect(status().isForbidden());

        // 4. Super admin retains full evidenceRef visibility
        MockHttpSession superSession = login(BOOTSTRAP_USER, BOOTSTRAP_PASS);
        MvcResult adminRes = mockMvc.perform(get("/api/v1/system-capabilities?systemKey=sys-c").session(superSession))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readTree(adminRes.getResponse().getContentAsString())
                .path("data").get(0).path("evidenceRef").asText()).isEqualTo("internal-secret-ref-sys-c");

        // 5. Revoke sys-a from roleA -> immediate refusal on next request
        RoleAccessPreviewResponse p = roleAccessService.previewAccess(superPrincipal, roleA.getId(),
                new RoleAccessPreviewRequest(
                        List.of(PermissionCodes.OBS_DASHBOARD_READ), List.of(), null, null, roleA.getVersion()), null);
        roleAccessService.commitAccess(superPrincipal, roleA.getId(),
                new RoleAccessCommitRequest(
                        List.of(PermissionCodes.OBS_DASHBOARD_READ), List.of(), null, null,
                        p.previewId(), roleA.getVersion(), "req-r3-rev-" + UUID.randomUUID()), null);
        MockHttpSession freshSession = login(actorUser.getUsername(), TEST_PASS);
        mockMvc.perform(get("/api/v1/system-capabilities?systemKey=sys-a").session(freshSession))
                .andExpect(status().isForbidden());
    }

    @Test
    void r3_graphDefinitionsScopedStrictlyToTraceRead() throws Exception {
        String defA = "{\"graphId\":\"g-a\",\"system\":\"sys-a\",\"nodes\":[{\"id\":\"n1\"}],\"edges\":[]}";
        String hashA = CanonicalJson.sha256Hex(defA);
        String defB = "{\"graphId\":\"g-b\",\"system\":\"sys-b\",\"nodes\":[{\"id\":\"n1\"}],\"edges\":[]}";
        String hashB = CanonicalJson.sha256Hex(defB);
        GraphTopology gA = new GraphTopology();
        gA.setSystemKey("sys-a");
        gA.setGraphId("g-a");
        gA.setContentHash(hashA);
        gA.setRevision(1L);
        gA.setTopologySource("OTLP");
        gA.setDefinitionJson(defA);
        gA.setCapturedAt(Instant.now());
        graphTopologyRepository.saveAndFlush(gA);
        GraphTopology gB = new GraphTopology();
        gB.setSystemKey("sys-b");
        gB.setGraphId("g-b");
        gB.setContentHash(hashB);
        gB.setRevision(1L);
        gB.setTopologySource("OTLP");
        gB.setDefinitionJson(defB);
        gB.setCapturedAt(Instant.now());
        graphTopologyRepository.saveAndFlush(gB);

        // sys-a has OBS_TRACE_READ -> 200
        mockMvc.perform(get("/api/v1/graph-definitions")
                        .param("systemKey", "sys-a").param("graphId", "g-a").param("contentHash", hashA)
                        .session(actorSession))
                .andExpect(status().isOk());

        // sys-b only has OBS_METRICS_READ (NOT OBS_TRACE_READ) -> 404 (not leaked!)
        mockMvc.perform(get("/api/v1/graph-definitions")
                        .param("systemKey", "sys-b").param("graphId", "g-b").param("contentHash", hashB)
                        .session(actorSession))
                .andExpect(status().isNotFound());
    }

    @Test
    void r3_feedbackInsightAuditAdminDiagnosticsAndSettingsScopedByOperation() throws Exception {
        // Seed sessions on sys-a and sys-b
        sessionRepository.saveAndFlush(Session.builder()
                .sessionId("sess-a-1").systemKey("sys-a").producer("prod-a")
                .startTime(Instant.now()).status("COMPLETED").build());
        sessionRepository.saveAndFlush(Session.builder()
                .sessionId("sess-b-1").systemKey("sys-b").producer("prod-b")
                .startTime(Instant.now()).status("COMPLETED").build());

        // Feedback write on sys-a succeeds; on sys-b (metrics-only, not INSIGHT_ACTION) returns 404
        mockMvc.perform(post("/api/v1/ai/satisfaction")
                        .session(actorSession).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"sess-a-1\",\"systemKey\":\"sys-a\",\"producer\":\"prod-a\",\"rating\":\"satisfied\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/ai/satisfaction")
                        .session(actorSession).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"sess-b-1\",\"systemKey\":\"sys-b\",\"producer\":\"prod-b\",\"rating\":\"satisfied\"}"))
                .andExpect(status().isNotFound());

        // Satisfaction read on sys-b returns 403; omitted returns only sys-a
        mockMvc.perform(get("/api/v1/ai/satisfaction?systemKey=sys-b").session(actorSession))
                .andExpect(status().isForbidden());
        MvcResult satRes = mockMvc.perform(get("/api/v1/ai/satisfaction").session(actorSession))
                .andExpect(status().isOk()).andReturn();
        assertThat(satRes.getResponse().getContentAsString()).contains("sys-a").doesNotContain("sys-b").doesNotContain("sys-c");

        // Insight audits: seed one on sys-a and one on sys-b -> recent only shows sys-a
        insightAuditRepository.saveAndFlush(InsightFindingAudit.builder()
                .eventId("ev-a-1").findingId("f-a").findingKind("CURRENT").action("CONFIRMED")
                .occurredAt(Instant.now()).scopeKind("SINGLE").appliedSystemsJson("[\"sys-a\"]")
                .systemKey("sys-a").build());
        insightAuditRepository.saveAndFlush(InsightFindingAudit.builder()
                .eventId("ev-b-1").findingId("f-b").findingKind("CURRENT").action("CONFIRMED")
                .occurredAt(Instant.now()).scopeKind("SINGLE").appliedSystemsJson("[\"sys-b\"]")
                .systemKey("sys-b").build());
        MvcResult auditRes = mockMvc.perform(get("/api/v1/ai/insights/v2/audit/recent").session(actorSession))
                .andExpect(status().isOk()).andReturn();
        JsonNode events = objectMapper.readTree(auditRes.getResponse().getContentAsString()).path("data").path("events");
        assertThat(events.size()).isEqualTo(1);
        assertThat(events.get(0).path("eventId").asText()).isEqualTo("ev-a-1");

        // Admin diagnostics (metric-rejections & session-event-quarantine): sys-b -> 403, sys-c -> 403, sys-a -> 200
        mockMvc.perform(get("/api/v1/admin/metric-rejections?systemKey=sys-b").session(actorSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/session-event-quarantine?systemKey=sys-b").session(actorSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/metric-rejections?systemKey=sys-a").session(actorSession))
                .andExpect(status().isOk());

        // Settings systems: actor has OBS_SETTINGS_READ on sys-a ONLY -> never returns sys-b or sys-c
        MvcResult settingsSys = mockMvc.perform(get("/api/v1/settings/systems").session(actorSession))
                .andExpect(status().isOk()).andReturn();
        JsonNode sysList = objectMapper.readTree(settingsSys.getResponse().getContentAsString()).path("data");
        assertThat(sysList.size()).isEqualTo(1);
        assertThat(sysList.get(0).path("systemKey").asText()).isEqualTo("sys-a");

        // Source capabilities: sys-c (sentinel) -> 403
        mockMvc.perform(get("/api/v1/source-capabilities?systemKey=sys-c").session(actorSession))
                .andExpect(status().isForbidden());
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
                            + "VALUES ('session-identity-v1', 'r3-ready', 'COMPLETED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        } else {
            jdbcTemplate.update(
                    "UPDATE obs_migration_state SET state = 'COMPLETED' WHERE migration_key = 'session-identity-v1'");
        }
    }

    private AuthRole createCustomRole(String code, Set<String> permCodes, Set<String> systemKeys) {
        RoleResponse created = roleAdminService.createRole(superPrincipal,
                new RoleCreateRequest(code, code, "R3 test role", List.copyOf(permCodes), List.copyOf(systemKeys)), null);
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
