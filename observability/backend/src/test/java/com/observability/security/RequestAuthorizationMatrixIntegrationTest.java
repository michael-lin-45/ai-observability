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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
        properties = {"observability.demo.seed-systems=true",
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
@org.springframework.context.annotation.Import(com.observability.support.MockMvcWithoutNonBlockingTransport.class)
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
    private com.observability.repository.UserSystemScopeRepository scopeRepository;

    @Autowired
    private AlertRuleRepository alertRuleRepository;

    @Autowired
    private BusinessEventRepository businessEventRepository;

    @Autowired private com.observability.ingest.GraphTopologyRepository graphTopologies;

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
        mockMvc.perform(get("/api/v1/admin/metric-rejections"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void publicQuarantineRequiresDiagnosticAuthorityEvenWithoutBusinessSystemScope() throws Exception {
        String path="/api/v1/admin/public-business-event-quarantine";
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        AuthUser viewer=createUser("VIEWER");
        mockMvc.perform(get(path).session(login(viewer,password))).andExpect(status().isForbidden());
        AuthUser diagnostics=createUser(customRole(PermissionCodes.OBS_ADMIN_DIAGNOSTICS));
        scopeRepository.deleteAll(scopeRepository.findByUserIdOrderBySystemKeyAsc(diagnostics.getId()));
        scopeRepository.flush();
        MvcResult response=mockMvc.perform(get(path).session(login(diagnostics,password)))
                .andExpect(status().isOk()).andReturn();
        assertThat(json(response).path("data").isArray()).isTrue();
        assertThat(json(response).path("data").size()).isLessThanOrEqualTo(16);
    }

    @Test
    void graphDefinitionReadRequiresExactSystemGraphHashAndCurrentReadScope() throws Exception {
        String graph="g-read-"+UUID.randomUUID();
        String definition=com.observability.ingest.CanonicalJson.canonicalize(objectMapper.readTree(
                "{\"graphId\":\""+graph+"\",\"nodes\":[{\"id\":\"a\",\"label\":\"节点\"}],\"edges\":[]}"));
        String hash=com.observability.ingest.CanonicalJson.sha256Hex(definition);
        var row=new com.observability.ingest.GraphTopology();
        row.setSystemKey("mbank-demo");row.setGraphId(graph);row.setContentHash(hash);
        row.setDefinitionJson(definition);row.setTopologySource("workflow_snapshot");row.setRevision(1);row.setCapturedAt(Instant.now());
        row.setDifyNodeTypesJson("{\"a\":\"llm\"}");
        graphTopologies.saveAndFlush(row);
        String path="/api/v1/graph-definitions";
        mockMvc.perform(get(path).param("systemKey","mbank-demo").param("graphId",graph).param("contentHash",hash))
                .andExpect(status().isUnauthorized());
        AuthUser metrics=createUser(customRole(PermissionCodes.OBS_METRICS_READ));
        mockMvc.perform(get(path).session(login(metrics,password)).param("systemKey","mbank-demo").param("graphId",graph).param("contentHash",hash))
                .andExpect(status().isForbidden());
        AuthUser trace=createUser(customRole(PermissionCodes.OBS_TRACE_READ));
        scopeRepository.deleteAll(scopeRepository.findByUserIdOrderBySystemKeyAsc(trace.getId()));scopeRepository.flush();
        MockHttpSession session=login(trace,password);
        mockMvc.perform(get(path).session(session).param("systemKey","mbank-demo").param("graphId",graph).param("contentHash",hash))
                .andExpect(status().isNotFound());
        grantMonitoringScope(trace);
        MvcResult found=mockMvc.perform(get(path).session(session).param("systemKey","mbank-demo").param("graphId",graph).param("contentHash",hash))
                .andExpect(status().isOk()).andReturn();
        assertThat(json(found).path("data").path("definitionJson").asText()).isEqualTo(definition);
        assertThat(json(found).at("/data/nodeLabels/a").asText()).isEqualTo("LLM 1");
        row.setDifyNodeTypesJson("{\"a\":\"Private custom title\"}");
        graphTopologies.saveAndFlush(row);
        MvcResult invalidLabels=mockMvc.perform(get(path).session(session).param("systemKey","mbank-demo")
                .param("graphId",graph).param("contentHash",hash)).andExpect(status().isOk()).andReturn();
        assertThat(json(invalidLabels).at("/data/nodeLabels").isMissingNode()).isTrue();
        for(String[] tuple:List.of(new String[]{"foreign-system",graph,hash},new String[]{"mbank-demo",graph+"-missing",hash},new String[]{"mbank-demo",graph,"0".repeat(64)}))
            mockMvc.perform(get(path).session(session).param("systemKey",tuple[0]).param("graphId",tuple[1]).param("contentHash",tuple[2]))
                    .andExpect(status().isNotFound());
        mockMvc.perform(get(path).session(session).param("systemKey","mbank-demo").param("graphId",graph).param("contentHash","bad"))
                .andExpect(status().isBadRequest());
        for(String invalid:List.of("{\"nodes\":[",definition.replace("节点","篡改"),definition.replace("\"a\"","\"13912345678\""))) {
            String requestedHash=invalid.contains("篡改")?hash:com.observability.ingest.CanonicalJson.sha256Hex(invalid);
            row.setDefinitionJson(invalid);row.setContentHash(requestedHash);graphTopologies.saveAndFlush(row);
            mockMvc.perform(get(path).session(session).param("systemKey","mbank-demo").param("graphId",graph).param("contentHash",requestedHash))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void graphDefinitionReadRejectsSensitiveNonIdentityTextAfterJsonEscapeDecoding() throws Exception {
        for(String sensitive:List.of("13912345678","sk-"+"A".repeat(32))) {
        String graph="g-escape-"+UUID.randomUUID();
        String escaped=sensitive.chars().mapToObj(c->String.valueOf((char)92)+"u"+String.format("%04x",c))
                .collect(java.util.stream.Collectors.joining());
        String raw="{\"graphId\":\""+graph+"\",\"nodes\":[{\"id\":\"a\",\"label\":\""+escaped+"\"}],\"edges\":[]}";
        assertThat(com.observability.ingest.IngestMaskingPolicy.wouldMaskText(raw)).isFalse();
        String canonical=com.observability.ingest.CanonicalJson.canonicalize(objectMapper.readTree(raw));
        assertThat(com.observability.ingest.IngestMaskingPolicy.wouldMaskText(canonical)).isTrue();
        String hash=com.observability.ingest.CanonicalJson.sha256Hex(canonical);
        var row=new com.observability.ingest.GraphTopology();row.setSystemKey("mbank-demo");row.setGraphId(graph);
        row.setContentHash(hash);row.setDefinitionJson(raw);row.setTopologySource("workflow_snapshot");
        row.setRevision(1);row.setCapturedAt(Instant.now());graphTopologies.saveAndFlush(row);
        AuthUser trace=createUser(customRole(PermissionCodes.OBS_TRACE_READ));
        MockHttpSession session=login(trace,password);
        for(String representationHash:List.of(hash,com.observability.ingest.CanonicalJson.sha256Hex(raw))) {
            row.setContentHash(representationHash);graphTopologies.saveAndFlush(row);
            mockMvc.perform(get("/api/v1/graph-definitions").session(session).param("systemKey","mbank-demo")
                    .param("graphId",graph).param("contentHash",representationHash)).andExpect(status().isNotFound());
        }
        }
    }

    @Test
    void graphDefinitionReadPreservesArchivedBytesWithEscapedSupplementaryCharacters() throws Exception {
        String graph="g-utf8-"+UUID.randomUUID();
        String escaped=String.valueOf((char)92)+"uD83D"+String.valueOf((char)92)+"uDE00";
        String raw="{\"edges\":[],\"graph_id\":\""+graph+"\",\"nodes\":[{\"description\":\"中文"+escaped+"\",\"id\":\"a\"}]}";
        String hash=com.observability.ingest.CanonicalJson.sha256Hex(raw);
        assertThat(hash).isNotEqualTo(com.observability.ingest.CanonicalJson.sha256Hex(
                com.observability.ingest.CanonicalJson.canonicalize(objectMapper.readTree(raw))));
        var row=new com.observability.ingest.GraphTopology();row.setSystemKey("mbank-demo");row.setGraphId(graph);
        row.setContentHash(hash);row.setDefinitionJson(raw);row.setTopologySource("workflow_snapshot");
        row.setRevision(1);row.setCapturedAt(Instant.now());graphTopologies.saveAndFlush(row);
        AuthUser trace=createUser(customRole(PermissionCodes.OBS_TRACE_READ));
        MvcResult response=mockMvc.perform(get("/api/v1/graph-definitions").session(login(trace,password))
                .param("systemKey","mbank-demo").param("graphId",graph).param("contentHash",hash))
                .andExpect(status().isOk()).andReturn();
        assertThat(json(response).path("data").path("definitionJson").asText().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * I-10 wants a method-level guard on top of the {@code /api/v1/admin/**} chain matcher, and R-41
     * wants the ledger read restricted to the caller's granted systems. The ledger is the artifact that
     * explains "why is this metric missing", so exposing another system's rejections is a leak, while
     * a reader with no grant is refused before any ledger query (Task1 zero-scope contract).
     */
    @Test
    @DisplayName("metric rejection ledger is anonymous-proof, authority-specific and scope-limited")
    void metricRejectionLedgerRefusesAnonymousAndForeignAuthoritiesAndScopesTheRows() throws Exception {
        mockMvc.perform(get("/api/v1/admin/metric-rejections"))
                .andExpect(status().isUnauthorized());

        AuthUser metricsUser = createUser(customRole(PermissionCodes.OBS_METRICS_READ));
        MockHttpSession metricsSession = login(metricsUser, password);
        mockMvc.perform(get("/api/v1/admin/metric-rejections").session(metricsSession))
                .andExpect(status().isForbidden());

        AuthUser diagnosticsUser = createUser(customRole(PermissionCodes.OBS_ADMIN_DIAGNOSTICS));
        scopeRepository.deleteAll(scopeRepository.findByUserIdOrderBySystemKeyAsc(diagnosticsUser.getId()));
        scopeRepository.flush();
        MockHttpSession diagnosticsSession = login(diagnosticsUser, password);
        mockMvc.perform(get("/api/v1/admin/metric-rejections").session(diagnosticsSession))
                .andExpect(status().isForbidden());
        grantMonitoringScope(diagnosticsUser);
        MvcResult granted = mockMvc.perform(
                        get("/api/v1/admin/metric-rejections").session(diagnosticsSession))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode payload = json(granted).path("data");
        assertThat(payload.path("applied_systems").isArray()).isTrue();
        assertThat(payload.path("applied_systems")).hasSize(1);
        assertThat(payload.path("applied_systems").get(0).asText()).isEqualTo("mbank-demo");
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
        mockMvc.perform(get("/api/v1/admin/metric-rejections").session(session))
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
        mockMvc.perform(get("/api/v1/admin/metric-rejections").session(session))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/diagnostics/dead-keys").session(session))
                .andExpect(status().isNotFound());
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
        // Approved 1025 boundary: login cookies cannot turn unbound public input into facts.
        assertThat(businessEventRepository.count()).isEqualTo(before);
        mockMvc.perform(get("/api/v1/metrics/catalog").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void publicPostBypassesPasswordChangeWhileMachinePostAndProtectedReadsAreDenied() throws Exception {
        AuthUser bootstrap = createUser("VIEWER", true);
        MockHttpSession session = login(bootstrap, password);
        String publicBody = "{\"event_id\":\"task3-must-change-public-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/must-change\"}";
        String machineBody = "{\"event_id\":\"task3-must-change-machine-" + UUID.randomUUID()
                + "\",\"event_type\":\"mbank_page_view\",\"page\":\"/must-change-legacy\"}";
        long before = businessEventRepository.count();

        mockMvc.perform(post("/api/v1/public/business-events").session(session)
                        .with(remote("198.51.100.92"))
                        .contentType("application/json").content(publicBody))
                .andExpect(status().isAccepted());
        mockMvc.perform(post("/api/v1/business-events").session(session)
                        .with(remote("198.51.100.93"))
                        .contentType("application/json").content(machineBody))
                .andExpect(status().isUnauthorized());
        assertThat(businessEventRepository.count()).isEqualTo(before);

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

    /**
     * AUTH-RBAC-021 逐码最小权限矩阵。
     *
     * <p>内置角色包只能证明"这一捆权限"的行为，证明不了单个权限码是否各自真的生效：码拼错、
     * matcher 被邻居规则抢先、或 @PreAuthorize 与链上不一致，在捆绑测试里都看不出来。
     * 因此每个码都要独立回答"只授它时它守卫的接口通、邻居码守卫的接口仍被 403 ACCESS_DENIED"。
     *
     * <p>{@code OBS_DASHBOARD_READ} 不在此列：它是前端路由/菜单投影权限，后端没有同名守卫
     * （总览大屏的数据来自 OBS_METRICS_READ 系列接口），口径见 42 §6。
     */
    @Test
    @DisplayName("every permission code is enforced on its own and does not leak into its neighbour")
    void everyPermissionCodeHasItsOwnNegativeBoundary() throws Exception {
        List<String> problems = new ArrayList<>();
        for (CodeProbe probe : CODE_PROBES) {
            AuthUser user = createUser(customRole(probe.code()));
            MockHttpSession session = login(user, password);
            CsrfContext csrf = csrf(session);

            MvcResult granted = execute(probe.grant(), session, csrf);
            if (isUnauthorizedOrDenied(granted)) {
                problems.add(probe.code() + " 只授该码时自己的接口被拒 " + describe(granted));
            }

            MvcResult denied = execute(probe.neighbour(), session, csrf);
            if (!isAccessDenied(denied)) {
                problems.add(probe.code() + " 只授该码时邻居接口未返回 403/ACCESS_DENIED " + describe(denied));
            }
        }
        assertThat(problems).isEmpty();
        ordinaryEndpointProbeCatalogExcludesOnlyDashboardAndRawDiagnostics();
    }

    /** Catalog-only RAW & explicit dashboard template permissions use separate gated paths, not this ordinary matrix. */
    @Test
    void ordinaryEndpointProbeCatalogExcludesOnlyDashboardAndRawDiagnostics() {
        Set<String> separate = Set.of(PermissionCodes.OBS_DASHBOARD_READ,
                PermissionCodes.OBS_TRACE_RAW_TEST_READ, PermissionCodes.OBS_TRACE_RAW_TEST_MANAGE,
                PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH, PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN);
        assertThat(PermissionCodes.ALL).containsAll(separate);
        Set<String> expected = new LinkedHashSet<>(PermissionCodes.ALL);
        expected.removeAll(separate);
        assertThat(CODE_PROBES).hasSize(23).extracting(CodeProbe::code)
                .doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    @DisplayName("dashboard template publish and assign permissions enforce dedicated HTTP boundaries")
    void dashboardTemplatePublishAndAssignHaveDedicatedBoundaries() throws Exception {
        AuthUser publisher = createUser(customRole(PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH));
        MockHttpSession pubSession = login(publisher, password);
        CsrfContext pubCsrf = csrf(pubSession);
        // Publisher can reach publish endpoint (fails with 400/404 business check, NOT 401/403)
        MvcResult pubGranted = execute(ProbeRequest.write("POST", "/api/v1/dashboard-templates/999999/publish"),
                pubSession, pubCsrf);
        assertThat(isUnauthorizedOrDenied(pubGranted)).isFalse();
        // Publisher cannot assign bindings
        MvcResult pubDenied = execute(ProbeRequest.write("PUT", "/api/v1/dashboard-bindings/role/999999"),
                pubSession, pubCsrf);
        assertThat(isAccessDenied(pubDenied)).isTrue();

        AuthUser assigner = createUser(customRole(PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN));
        MockHttpSession assignSession = login(assigner, password);
        CsrfContext assignCsrf = csrf(assignSession);
        // Assigner can reach binding endpoint (fails with 400/404 business check, NOT 401/403)
        MvcResult assignGranted = execute(ProbeRequest.write("PUT", "/api/v1/dashboard-bindings/role/999999"),
                assignSession, assignCsrf);
        assertThat(isUnauthorizedOrDenied(assignGranted)).isFalse();
        // Assigner cannot publish templates
        MvcResult assignDenied = execute(ProbeRequest.write("POST", "/api/v1/dashboard-templates/999999/publish"),
                assignSession, assignCsrf);
        assertThat(isAccessDenied(assignDenied)).isTrue();
    }

    private record CodeProbe(String code, ProbeRequest grant, ProbeRequest neighbour) {
    }

    private record ProbeRequest(String method, String path, String body) {
        static ProbeRequest read(String path) {
            return new ProbeRequest("GET", path, null);
        }

        static ProbeRequest write(String method, String path) {
            return new ProbeRequest(method, path, "{}");
        }
    }

    private static final List<CodeProbe> CODE_PROBES = List.of(
            new CodeProbe(PermissionCodes.OBS_METRICS_READ,
                    ProbeRequest.read("/api/v1/metrics/clock-skew-rejections"), ProbeRequest.read("/api/v1/sessions")),
            new CodeProbe(PermissionCodes.OBS_SESSION_READ,
                    ProbeRequest.read("/api/v1/sessions"), ProbeRequest.read("/api/v1/traces")),
            new CodeProbe(PermissionCodes.OBS_TRACE_READ,
                    ProbeRequest.read("/api/v1/traces"), ProbeRequest.read("/api/v1/logs")),
            new CodeProbe(PermissionCodes.OBS_LOG_READ,
                    ProbeRequest.read("/api/v1/logs"), ProbeRequest.read("/api/v1/metrics/catalog")),
            new CodeProbe(PermissionCodes.OBS_INSIGHT_READ,
                    ProbeRequest.read("/api/v1/ai/insights"),
                    ProbeRequest.write("POST", "/api/v1/ai/insights/refresh")),
            new CodeProbe(PermissionCodes.OBS_INSIGHT_ACTION,
                    ProbeRequest.write("POST", "/api/v1/ai/insights/refresh"),
                    ProbeRequest.read("/api/v1/ai/insights")),
            new CodeProbe(PermissionCodes.OBS_ALERT_READ,
                    ProbeRequest.read("/api/v1/alerts/rules"),
                    ProbeRequest.write("POST", "/api/v1/alerts/rules")),
            new CodeProbe(PermissionCodes.OBS_ALERT_WRITE,
                    ProbeRequest.write("POST", "/api/v1/alerts/rules"),
                    ProbeRequest.read("/api/v1/alerts/rules")),
            new CodeProbe(PermissionCodes.OBS_DISPLAY_CONFIG_READ,
                    ProbeRequest.read("/api/v1/display-config"),
                    ProbeRequest.write("PUT", "/api/v1/display-config")),
            new CodeProbe(PermissionCodes.OBS_DISPLAY_CONFIG_WRITE,
                    ProbeRequest.write("PUT", "/api/v1/display-config"),
                    ProbeRequest.read("/api/v1/display-config")),
            new CodeProbe(PermissionCodes.OBS_METRIC_DICT_READ,
                    ProbeRequest.read("/api/v1/metric-dictionary/entries"),
                    ProbeRequest.write("POST", "/api/v1/metric-dictionary/validate")),
            new CodeProbe(PermissionCodes.OBS_METRIC_DICT_WRITE,
                    ProbeRequest.write("POST", "/api/v1/metric-dictionary/validate"),
                    ProbeRequest.read("/api/v1/metric-dictionary/entries")),
            new CodeProbe(PermissionCodes.OBS_METRIC_DICT_PUBLISH,
                    ProbeRequest.write("POST", "/api/v1/metric-dictionary/publish"),
                    ProbeRequest.write("POST", "/api/v1/metric-dictionary/validate")),
            new CodeProbe(PermissionCodes.OBS_SETTINGS_READ,
                    ProbeRequest.read("/api/v1/settings"),
                    new ProbeRequest("PATCH", "/api/v1/settings", "{\"redactUserData\":\"not-a-boolean\"}")),
            new CodeProbe(PermissionCodes.OBS_SETTINGS_WRITE,
                    new ProbeRequest("PATCH", "/api/v1/settings", "{\"redactUserData\":\"not-a-boolean\"}"),
                    ProbeRequest.read("/api/v1/settings")),
            new CodeProbe(PermissionCodes.OBS_PROMPT_READ,
                    ProbeRequest.read("/api/v1/ai/prompt-versions"),
                    ProbeRequest.write("POST", "/api/v1/ai/prompt-versions")),
            new CodeProbe(PermissionCodes.OBS_PROMPT_WRITE,
                    ProbeRequest.write("POST", "/api/v1/ai/prompt-versions"),
                    ProbeRequest.read("/api/v1/ai/prompt-versions")),
            new CodeProbe(PermissionCodes.OBS_USER_READ,
                    ProbeRequest.read("/api/v1/security/users"),
                    ProbeRequest.write("POST", "/api/v1/security/users")),
            new CodeProbe(PermissionCodes.OBS_USER_WRITE,
                    ProbeRequest.write("POST", "/api/v1/security/users"),
                    ProbeRequest.read("/api/v1/security/users")),
            new CodeProbe(PermissionCodes.OBS_ROLE_READ,
                    ProbeRequest.read("/api/v1/security/roles"),
                    ProbeRequest.write("POST", "/api/v1/security/roles")),
            new CodeProbe(PermissionCodes.OBS_ROLE_WRITE,
                    ProbeRequest.write("POST", "/api/v1/security/roles"),
                    ProbeRequest.read("/api/v1/security/roles")),
            new CodeProbe(PermissionCodes.OBS_SECURITY_AUDIT_READ,
                    ProbeRequest.read("/api/v1/security/audit-events"),
                    ProbeRequest.read("/api/v1/security/users")),
            new CodeProbe(PermissionCodes.OBS_ADMIN_DIAGNOSTICS,
                    ProbeRequest.read("/api/v1/admin/metric-rejections"),
                    ProbeRequest.read("/api/v1/metrics/catalog")));

    private MvcResult execute(ProbeRequest request, MockHttpSession session, CsrfContext csrf) throws Exception {
        MockHttpServletRequestBuilder builder = switch (request.method()) {
            case "GET" -> get(request.path());
            case "POST" -> post(request.path());
            case "PUT" -> put(request.path());
            case "PATCH" -> patch(request.path());
            case "DELETE" -> delete(request.path());
            default -> throw new IllegalArgumentException("unsupported probe method " + request.method());
        };
        builder.session(session).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token());
        if (!"GET".equals(request.method())) {
            builder.contentType(MediaType.APPLICATION_JSON).content(request.body());
        }
        return mockMvc.perform(builder).andReturn();
    }

    private static boolean isUnauthorizedOrDenied(MvcResult result) {
        int status = result.getResponse().getStatus();
        return status == 401 || status == 403;
    }

    /** 必须是权限拒绝本身，而不是 CSRF 或认证失败顶替出来的 403。 */
    private boolean isAccessDenied(MvcResult result) throws Exception {
        return result.getResponse().getStatus() == 403
                && json(result).path("code").asInt() == 403001;
    }

    private String describe(MvcResult result) throws Exception {
        return "status=" + result.getResponse().getStatus()
                + " code=" + json(result).path("code").asText();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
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
        AuthUser user = userRepository.saveAndFlush(AuthUser.builder()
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
        // Newly created accounts are outside the completed bootstrap qualification cutoff.
        // The permission matrix's positive side needs an explicit grant; role authority alone is insufficient.
        grantMonitoringScope(user);
        return user;
    }

    private void grantMonitoringScope(AuthUser user) {
        scopeRepository.saveAndFlush(com.observability.model.ObsUserSystemScope.builder()
                .userId(user.getId()).systemKey("mbank-demo").grantedBy("test-controlled-grant")
                .createdAt(Instant.now()).build());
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
