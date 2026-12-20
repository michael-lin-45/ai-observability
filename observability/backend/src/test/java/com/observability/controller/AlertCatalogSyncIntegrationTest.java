package com.observability.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.MetricObservation;
import com.observability.metrics.SqlMetricQueryAdapter;
import com.observability.metrics.catalog.CatalogRevisionConflictException;
import com.observability.metrics.catalog.MetricCatalogDocument;
import com.observability.metrics.catalog.MetricCatalogStore;
import com.observability.metrics.catalog.MetricDictionaryService;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.service.AlertCatalogSyncService;
import com.observability.service.AlertService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ObservabilityBackendApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {"observability.demo.seed-systems=true",
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.sql.init.mode=never",
                "observability.demo.seed-business-events=false",
                "observability.alerts.scheduler-enabled=false",
                "observability.alerts.evaluation-source=sql",
                "observability.metrics.query-source=sql",
                "observability.metrics.cache.enabled=false",
                "spring.task.scheduling.enabled=false"
        })
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@org.springframework.context.annotation.Import(com.observability.support.MockMvcWithoutNonBlockingTransport.class)
class AlertCatalogSyncIntegrationTest {

    private static final String BOOTSTRAP_USERNAME = "alert-sync-bootstrap-" + UUID.randomUUID();
    private static final String BOOTSTRAP_PASSWORD = "P@" + UUID.randomUUID() + "!9";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:alert-sync-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("OBS_BOOTSTRAP_ADMIN_USERNAME", () -> BOOTSTRAP_USERNAME);
        registry.add("OBS_BOOTSTRAP_ADMIN_PASSWORD", () -> BOOTSTRAP_PASSWORD);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AuthUserRepository userRepository;
    @Autowired private AuthRoleRepository roleRepository;
    @Autowired private UserSystemScopeRepository scopeRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AlertRuleRepository alertRuleRepository;
    @Autowired private AlertEventRepository alertEventRepository;
    @Autowired private SqlMetricQueryAdapter sqlMetricQueryAdapter;
    @Autowired private BackendMetricCatalog catalog;
    @Autowired private MetricCatalogStore catalogStore;
    @Autowired private MetricDictionaryService dictionary;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AlertService alertService;
    @Autowired private PlatformTransactionManager transactions;
    @MockitoSpyBean private AlertCatalogSyncService alertCatalogSync;
    @Autowired private com.observability.ingest.ObsSystemRepository systemRepository;
    @Autowired private com.observability.repository.SecurityAuditEventRepository securityAuditEventRepository;

    private String password;

    @BeforeEach
    void setUp() {
        password = "T@" + UUID.randomUUID() + "!9";
        alertEventRepository.deleteAll();
    }

    @Test
    void syncEvaluateAckAndResolveClosedLoopEnforcesPermissionsAndSystemScope() throws Exception {
        // 1. Anonymous and VIEWER cannot sync or evaluate
        mockMvc.perform(post("/api/v1/alerts/rules/sync-from-catalog"))
                .andExpect(status().isForbidden()); // CSRF or auth before login

        AuthUser viewer = createUser("VIEWER");
        MockHttpSession viewerSession = login(viewer, password);
        CsrfToken viewerCsrf = csrf(viewerSession);
        mockMvc.perform(post("/api/v1/alerts/rules/sync-from-catalog").session(viewerSession)
                        .cookie(viewerCsrf.cookie()).header(viewerCsrf.header(), viewerCsrf.token()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/alerts/rules/sync-from-dictionary").param("dryRun", "true")
                        .session(viewerSession).cookie(viewerCsrf.cookie())
                        .header(viewerCsrf.header(), viewerCsrf.token()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/alerts/evaluate").session(viewerSession)
                        .cookie(viewerCsrf.cookie()).header(viewerCsrf.header(), viewerCsrf.token()))
                .andExpect(status().isForbidden());

        AuthUser operatorWithoutGrant = createUser("OPERATOR");
        MockHttpSession noScopeSession = login(operatorWithoutGrant, password);
        CsrfToken noScopeCsrf = csrf(noScopeSession);
        mockMvc.perform(post("/api/v1/alerts/evaluate").session(noScopeSession)
                        .cookie(noScopeCsrf.cookie()).header(noScopeCsrf.header(), noScopeCsrf.token()))
                .andExpect(status().isForbidden());

        // 2. OPERATOR can sync from catalog, edit a synced rule into CUSTOM, and evaluate
        registerSystem("mbank-demo", "spring-ai-v1");
        registerSystem("mobile-bank-jiuwen-java", "jiuwen-v1");
        registerSystem("credit-mall-lc", "langchain-v1");
        AuthUser operator = createUser("OPERATOR");
        scopeRepository.saveAndFlush(ObsUserSystemScope.builder()
                .userId(operator.getId()).systemKey("mobile-bank-jiuwen-java")
                .grantedBy("test").createdAt(Instant.now()).build());
        scopeRepository.saveAndFlush(ObsUserSystemScope.builder()
                .userId(operator.getId()).systemKey("credit-mall-lc")
                .grantedBy("test").createdAt(Instant.now()).build());

        MockHttpSession opSession = login(operator, password);
        CsrfToken opCsrf = csrf(opSession);

        long ruleCountBefore = alertRuleRepository.count();
        MvcResult previewResponse = mockMvc.perform(post("/api/v1/alerts/rules/sync-from-dictionary")
                        .param("dryRun", "true").session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode preview = objectMapper.readTree(previewResponse.getResponse().getContentAsString()).path("data");
        assertThat(preview.path("dryRun").asBoolean()).isTrue();
        assertThat(preview.path("created").asInt()).isGreaterThanOrEqualTo(14);
        assertThat(preview.path("items").size()).isEqualTo(preview.path("created").asInt());
        assertThat(alertRuleRepository.count()).isEqualTo(ruleCountBefore);
        String previewRevision = preview.path("previewRevision").asText();
        assertThat(previewRevision).matches("[0-9a-f]{64}");
        mockMvc.perform(post("/api/v1/alerts/rules/sync-from-catalog").session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isConflict());
        assertThat(alertRuleRepository.count()).isEqualTo(ruleCountBefore);

        MvcResult syncRes = mockMvc.perform(post("/api/v1/alerts/rules/sync-from-catalog").session(opSession)
                        .param("previewRevision", previewRevision)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode syncData = objectMapper.readTree(syncRes.getResponse().getContentAsString()).path("data");
        assertThat(syncData.path("createdCount").asInt()).isGreaterThanOrEqualTo(14);
        assertThat(syncData.path("items")).isEqualTo(preview.path("items"));

        // Edit RUN-003 synced rule -> becomes CUSTOM and protected on subsequent sync
        AlertRule run003Rule = alertRuleRepository.findByCatalogMetricId("RUN-003").stream()
                .findFirst()
                .orElseThrow();
        String beforeEdit = alertCatalogSync.previewFromCatalog().previewRevision();
        mockMvc.perform(put("/api/v1/alerts/rules/" + run003Rule.getId()).session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token())
                        .contentType("application/json")
                        .content("{\"ruleName\":\"自定义首响规则\",\"metricId\":\"RUN-003\",\"operator\":\">\",\"threshold\":4500.0,\"severity\":\"WARNING\",\"enabled\":true}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/alerts/rules/sync-from-catalog").session(opSession)
                        .param("previewRevision", beforeEdit)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isConflict());
        MvcResult resyncRes = mockMvc.perform(post("/api/v1/alerts/rules/sync-from-catalog").session(opSession)
                        .param("previewRevision", alertCatalogSync.previewFromCatalog().previewRevision())
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode resyncData = objectMapper.readTree(resyncRes.getResponse().getContentAsString()).path("data");
        assertThat(resyncData.path("skippedCustomCount").asInt()).isEqualTo(1);
        AlertRule preserved = alertRuleRepository.findById(run003Rule.getId()).orElseThrow();
        assertThat(preserved.getSource()).isEqualTo(AlertCatalogSyncService.SOURCE_CUSTOM);
        assertThat(preserved.getThreshold()).isEqualTo(4500.0);

        // 3. Both systems breach. The OPERATOR is authorized only for Jiuwen and credit-mall.
        Instant now = Instant.now();
        var q = catalog.governQuery("RUN-003", null, now.minusSeconds(300), now, "5m", Map.of());
        for (String systemKey : List.of("mobile-bank-jiuwen-java", "mbank-demo")) {
            sqlMetricQueryAdapter.ingest(MetricObservation.createRaw(
                    "RUN-003", q.canonicalName(),
                    now.minusSeconds(60), now, "5m",
                    6100.0, 10.0, 61000.0, 2000.0, 6100.0, 7200.0,
                    List.of(), List.of(), q.tags(),
                    MetricInstrument.TIMER, MetricAggregationTemporality.DELTA,
                    "fixture", MetricDataStatus.FRESH, now).withSystemKey(systemKey));
        }

        MvcResult evalRes = mockMvc.perform(post("/api/v1/alerts/evaluate").session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode evalData = objectMapper.readTree(evalRes.getResponse().getContentAsString()).path("data");
        assertThat(evalData.path("evaluatedSystems").asInt()).isEqualTo(2);
        assertThat(evalData.path("firedEvents").asInt()).isEqualTo(1);
        assertThat(alertEventRepository.findByRuleIdOrderByTriggeredAtDesc(run003Rule.getId()))
                .extracting(AlertEvent::getSystemKey).containsExactly("mobile-bank-jiuwen-java");
        AlertRule afterScopedEvaluation = alertRuleRepository.findById(run003Rule.getId()).orElseThrow();
        assertThat(afterScopedEvaluation.getCurrentValue()).isEqualTo(preserved.getCurrentValue());
        assertThat(afterScopedEvaluation.getLastEvaluatedAt()).isEqualTo(preserved.getLastEvaluatedAt());
        assertThat(afterScopedEvaluation.getDataSourceStatus()).isEqualTo(preserved.getDataSourceStatus());

        // 4. Scoped event query returns event for mobile-bank-jiuwen-java, empty for credit-mall-lc
        MvcResult lcEventsRes = mockMvc.perform(get("/api/v1/alerts/events").session(opSession)
                        .param("systemKey", "credit-mall-lc"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readTree(lcEventsRes.getResponse().getContentAsString())
                .path("data").path("content")).isEmpty();

        MvcResult jwEventsRes = mockMvc.perform(get("/api/v1/alerts/events").session(opSession)
                        .param("systemKey", "mobile-bank-jiuwen-java"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode content = objectMapper.readTree(jwEventsRes.getResponse().getContentAsString())
                .path("data").path("content");
        assertThat(content).hasSize(1);
        JsonNode evt = content.get(0);
        long eventId = evt.path("id").asLong();
        assertThat(evt.path("systemKey").asText()).isEqualTo("mobile-bank-jiuwen-java");
        assertThat(evt.path("metricId").asText()).isEqualTo("RUN-003");
        assertThat(evt.path("observedValue").asDouble()).isEqualTo(6100.0);
        assertThat(evt.path("threshold").asDouble()).isEqualTo(4500.0);
        assertThat(evt.path("status").asText()).isEqualTo("FIRING");

        // 5. Ack & Resolve
        String ackPath = "/api/v1/alerts/events/" + eventId + "/ack";
        mockMvc.perform(post(ackPath).session(opSession)).andExpect(status().isForbidden());
        mockMvc.perform(post(ackPath).session(viewerSession)
                        .cookie(viewerCsrf.cookie()).header(viewerCsrf.header(), viewerCsrf.token()))
                .andExpect(status().isForbidden());
        assertThat(alertEventRepository.findById(eventId).orElseThrow().getStatus()).isEqualTo("FIRING");
        MvcResult ackRes = mockMvc.perform(post("/api/v1/alerts/events/" + eventId + "/ack").session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token())
                        .param("systemKey", "mobile-bank-jiuwen-java"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode acknowledged = objectMapper.readTree(ackRes.getResponse().getContentAsString()).path("data");
        assertThat(acknowledged.path("status").asText()).isEqualTo("ACKED");
        assertThat(acknowledged.path("ackBy").asText()).isEqualTo(operator.getUsername());
        assertThat(acknowledged.path("ackAt").asText()).isNotBlank();
        assertThat(acknowledged.path("ackNote").isNull()).isTrue();
        assertThat(acknowledged.has("acknowledgedBy")).isFalse();
        MvcResult repeated = mockMvc.perform(post(ackPath).session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"follow-up\"}"))
                .andExpect(status().isOk()).andReturn();
        assertThat(objectMapper.readTree(repeated.getResponse().getContentAsString()).path("data")).isEqualTo(acknowledged);

        MvcResult resolveRes = mockMvc.perform(post("/api/v1/alerts/events/" + eventId + "/resolve").session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token())
                        .param("systemKey", "mobile-bank-jiuwen-java"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readTree(resolveRes.getResponse().getContentAsString())
                .path("data").path("status").asText()).isEqualTo("RESOLVED");
        mockMvc.perform(post(ackPath).session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isConflict());
        AlertEvent afterResolve = alertEventRepository.findById(eventId).orElseThrow();
        assertThat(afterResolve.getAckBy()).isEqualTo(operator.getUsername());
        assertThat(afterResolve.getAckAt().toString()).isEqualTo(acknowledged.path("ackAt").asText());

        // A full-scope administrator evaluates the other registered system through the same endpoint.
        MockHttpSession adminSession = login(createUser("SUPER_ADMIN"), password);
        CsrfToken adminCsrf = csrf(adminSession);
        mockMvc.perform(post("/api/v1/alerts/evaluate").session(adminSession)
                        .cookie(adminCsrf.cookie()).header(adminCsrf.header(), adminCsrf.token()))
                .andExpect(status().isOk());
        List<AlertEvent> allRun003Events = alertEventRepository.findByRuleIdOrderByTriggeredAtDesc(run003Rule.getId());
        assertThat(allRun003Events).extracting(AlertEvent::getSystemKey).contains("mbank-demo");

        // 6. Operator without mbank-demo scope receives HTTP 404 + ACCESS_DENIED audit on GET/ack/resolve
        AlertEvent foreignEvent = allRun003Events.stream()
                .filter(e -> "mbank-demo".equals(e.getSystemKey()))
                .findFirst()
                .orElseThrow();
        long foreignEventId = foreignEvent.getId();
        mockMvc.perform(get("/api/v1/alerts/events/" + foreignEventId).session(opSession))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/alerts/events/" + foreignEventId + "/ack").session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/alerts/events/" + foreignEventId + "/resolve").session(opSession)
                        .cookie(opCsrf.cookie()).header(opCsrf.header(), opCsrf.token()))
                .andExpect(status().isNotFound());
        assertThat(alertEventRepository.findById(foreignEventId).orElseThrow().getStatus()).isEqualTo("FIRING");
        assertThat(securityAuditEventRepository.findAll())
                .filteredOn(a -> "ACCESS_DENIED".equals(a.getAction())
                        && "ALERT_EVENT".equals(a.getTargetType())
                        && String.valueOf(foreignEventId).equals(a.getTargetId())
                        && "DENIED".equals(a.getOutcome())
                        && a.getDetailsJson() != null
                        && a.getDetailsJson().contains("mbank-demo"))
                .hasSizeGreaterThanOrEqualTo(3);

        AlertRule managed = alertRuleRepository.findByCatalogMetricId("QLT-023").stream().findFirst().orElseThrow();
        String modePath = "/api/v1/alerts/rules/" + managed.getId() + "/sync-mode";
        String lockBody = "{\"syncMode\":\"LOCKED\"}";
        mockMvc.perform(put(modePath).session(viewerSession).cookie(viewerCsrf.cookie())
                        .header(viewerCsrf.header(), viewerCsrf.token()).contentType("application/json").content(lockBody))
                .andExpect(status().isForbidden());
        MvcResult lockedResponse = mockMvc.perform(put(modePath).session(opSession).cookie(opCsrf.cookie())
                        .header(opCsrf.header(), opCsrf.token()).contentType("application/json").content(lockBody))
                .andExpect(status().isOk()).andReturn();
        JsonNode locked = objectMapper.readTree(lockedResponse.getResponse().getContentAsString()).path("data");
        assertThat(locked.path("syncMode").asText()).isEqualTo("LOCKED");
        assertThat(locked.path("source").asText()).isEqualTo(AlertCatalogSyncService.SOURCE_CATALOG_SYNC);
        assertThat(locked.path("catalogDrift").asBoolean()).isFalse();
        assertThat(alertRuleRepository.findById(managed.getId()).orElseThrow().getSyncMode())
                .isEqualTo(AlertRule.SyncMode.LOCKED);
    }

    @Test
    void concurrentAcknowledgmentsKeepTheFirstReceiptAndOnlyFiringCanTransition() throws Exception {
        String system = "mbank-demo";
        AlertEvent firing = alertEventRepository.saveAndFlush(AlertEvent.builder().systemKey(system)
                .status("FIRING").triggeredAt(Instant.now()).build());
        AlertEvent suppressed = alertEventRepository.saveAndFlush(AlertEvent.builder().systemKey(system)
                .status("SUPPRESSED").triggeredAt(Instant.now()).build());
        Long id = firing.getId();
        assertThat(alertService.ackEvent(id, "mobile-bank-jiuwen-java", "foreign", null)).isNull();
        assertThat(alertService.ackEvent(suppressed.getId(), system, "operator", null).getStatus()).isEqualTo("SUPPRESSED");
        assertThatThrownBy(() -> alertService.ackEvent(id, system, "operator", "x".repeat(513)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(alertEventRepository.findById(id).orElseThrow().getStatus()).isEqualTo("FIRING");

        String note = "x".repeat(512);
        CountDownLatch firstUpdated = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var winner = workers.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                AlertEvent acked = alertService.ackEvent(id, system, "first-operator", note);
                firstUpdated.countDown();
                try {
                    if (!secondEntered.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("second acknowledgment did not start");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return acked;
            }));
            assertThat(firstUpdated.await(10, TimeUnit.SECONDS)).isTrue();
            var replay = workers.submit(() -> {
                secondEntered.countDown();
                return alertService.ackEvent(id, system, "second-operator", "replacement");
            });
            AlertEvent expected = winner.get(10, TimeUnit.SECONDS);
            assertThat(expected.getAckAt()).isNotNull();
            AlertEvent receipt = replay.get(10, TimeUnit.SECONDS);
            assertThat(receipt.getStatus()).isEqualTo("ACKED");
            assertThat(receipt.getAckBy()).isEqualTo("first-operator");
            assertThat(receipt.getAckAt()).isEqualTo(expected.getAckAt());
            assertThat(receipt.getAckNote()).isEqualTo(note);
            assertThat(alertEventRepository.findById(id).orElseThrow().getAckNote()).isEqualTo(note);
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void publicationRollsBackDictionaryAndFlushedAlertChangesBeforeRetry() {
        alertCatalogSync.syncFromCatalog(alertCatalogSync.previewFromCatalog().previewRevision());
        String metricId = "RUN-004";
        AlertRule managed = alertRuleRepository.findByCatalogMetricId(metricId).get(0);
        AlertEvent event = alertEventRepository.saveAndFlush(AlertEvent.builder()
                .ruleId(managed.getId()).metricId(metricId).systemKey("mbank-demo")
                .status("FIRING").triggeredAt(Instant.now()).build());
        MetricCatalogDocument current = dictionary.getDraft(metricId);
        Map<String, Object> payload = new LinkedHashMap<>(current.payload());
        payload.put("targetStatus", "UNSET");
        dictionary.updateDraft(metricId, new MetricCatalogDocument(
                current.metricId(), current.dimension(), current.subDimension(), current.dataSource(),
                current.implementationMethod(), current.collection(), current.businessPriority(),
                current.implementationPriority(), current.implementationStatus(), current.displayName(), payload),
                catalogStore.draftVersion().revision());
        var active = catalogStore.activeVersion();
        var draft = catalogStore.draftVersion();
        var runtime = catalog.catalogEnvelope();
        int versionCount = catalogStore.listVersions().size();

        AlertCatalogSyncService syncTarget = AopTestUtils.getUltimateTargetObject(alertCatalogSync);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            alertRuleRepository.flush();
            assertThat(alertRuleRepository.findById(managed.getId()).orElseThrow().getEnabled()).isFalse();
            assertThat(alertEventRepository.findById(event.getId()).orElseThrow().getResolveReason())
                    .isEqualTo(AlertEvent.ResolveReason.SLO_DISABLED);
            throw new IllegalStateException("sync failure after rule and event writes");
        }).when(syncTarget).syncPublication(any());
        try {
            assertThatThrownBy(() -> dictionary.publishDraft("rollback probe", draft.revision()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("sync failure after rule and event writes");
        } finally {
            reset(syncTarget);
        }

        assertThat(catalogStore.activeVersion()).isEqualTo(active);
        assertThat(catalogStore.draftVersion()).isEqualTo(draft);
        assertThat(dictionary.getDraft(metricId).payload()).containsEntry("targetStatus", "UNSET");
        assertThat(catalogStore.listVersions()).hasSize(versionCount);
        assertThat(catalog.catalogEnvelope()).isEqualTo(runtime);
        assertThat(alertRuleRepository.findById(managed.getId()).orElseThrow().getEnabled()).isTrue();
        assertThat(alertEventRepository.findById(event.getId()).orElseThrow()).satisfies(row -> {
            assertThat(row.getStatus()).isEqualTo("FIRING");
            assertThat(row.getResolveReason()).isNull();
        });

        var published = dictionary.publishDraft("retry same draft revision", draft.revision());
        assertThat(published.active().id()).isEqualTo(draft.id());
        assertThat(published.active().versionCode()).isEqualTo(published.alertSync().catalogVersion());
        var persisted = catalogStore.activeVersion();
        assertThat(persisted).usingRecursiveComparison().ignoringFields("publishedAt").isEqualTo(published.active());
        assertThat(Duration.between(persisted.publishedAt(), published.active().publishedAt()).abs().toNanos())
                .isLessThanOrEqualTo(1_000);
        assertThat(catalogStore.listVersions()).hasSize(versionCount + 1);
        assertThat(catalog.catalogEnvelope().contentSha256()).isEqualTo(published.active().contentSha256());
        assertThat(alertRuleRepository.findById(managed.getId()).orElseThrow().getEnabled()).isFalse();
        assertThat(alertEventRepository.findById(event.getId()).orElseThrow().getResolveReason())
                .isEqualTo(AlertEvent.ResolveReason.SLO_DISABLED);
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void concurrentPublicationAppliesTheSameEditedDraftOnlyOnce() throws Exception {
        String metricId = "QLT-011";
        alertCatalogSync.syncFromCatalog(alertCatalogSync.previewFromCatalog().previewRevision());
        AlertRule before = alertRuleRepository.findByCatalogMetricId(metricId).get(0);
        assertThat(before.getThreshold()).isEqualTo(0.08);
        String beforePublication = alertCatalogSync.previewFromCatalog().previewRevision();
        updateDraftThreshold(metricId, "riskThreshold", "6%");
        var originalActive = catalogStore.activeVersion();
        var submittedDraft = catalogStore.draftVersion();
        int originalVersionCount = catalogStore.listVersions().size();

        CountDownLatch ruleWriteFlushed = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch contendersStarted = new CountDownLatch(3);
        AlertCatalogSyncService syncTarget = AopTestUtils.getUltimateTargetObject(alertCatalogSync);
        doAnswer(invocation -> {
            var result = invocation.callRealMethod();
            alertRuleRepository.flush();
            ruleWriteFlushed.countDown();
            assertThat(allowCommit.await(20, TimeUnit.SECONDS)).isTrue();
            return result;
        }).when(syncTarget).syncPublication(any());

        var workers = Executors.newFixedThreadPool(4);
        try {
            var first = workers.submit(() -> dictionary.publishDraft("submitted draft", submittedDraft.revision()));
            assertThat(ruleWriteFlushed.await(20, TimeUnit.SECONDS)).isTrue();

            var second = workers.submit(() -> {
                contendersStarted.countDown();
                return dictionary.publishDraft("duplicate submission", submittedDraft.revision());
            });
            var preview = workers.submit(() -> {
                contendersStarted.countDown();
                return alertCatalogSync.previewFromCatalog();
            });
            var staleConfirmation = workers.submit(() -> {
                contendersStarted.countDown();
                return alertCatalogSync.syncFromCatalog(beforePublication);
            });

            assertThat(contendersStarted.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> preview.get(250, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            assertThatThrownBy(() -> staleConfirmation.get(250, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            assertThat(catalogStore.activeVersion()).isEqualTo(originalActive);
            assertThat(catalog.catalogEnvelope().catalogVersion()).isEqualTo(originalActive.versionCode());
            assertThat(alertRuleRepository.findById(before.getId()).orElseThrow().getThreshold()).isEqualTo(0.08);

            allowCommit.countDown();
            var publishResult = first.get(20, TimeUnit.SECONDS);
            var concurrentPreview = preview.get(20, TimeUnit.SECONDS);
            assertThatThrownBy(() -> second.get(20, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(CatalogRevisionConflictException.class);
            assertThatThrownBy(() -> staleConfirmation.get(20, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(AlertCatalogSyncService.PreviewConflict.class);

            var active = catalogStore.activeVersion();
            assertThat(active.id()).isEqualTo(submittedDraft.id());
            assertThat(active.versionCode()).isEqualTo(publishResult.active().versionCode());
            assertThat(active.changeSummary()).isEqualTo("submitted draft");
            assertThat(catalogStore.draftVersion().baseVersionId()).isEqualTo(active.id());
            assertThat(catalogStore.listVersions()).hasSize(originalVersionCount + 1);
            assertThat(catalog.catalogEnvelope().contentSha256()).isEqualTo(active.contentSha256());
            assertThat(publishResult.alertSync().catalogVersion()).isEqualTo(active.versionCode());
            assertThat(publishResult.alertSync().items()).containsExactly(
                    new AlertCatalogSyncService.SyncChange(
                            metricId, before.getId(), AlertCatalogSyncService.SyncChange.Action.UPDATE));
            assertThat(concurrentPreview.catalogVersion()).isEqualTo(active.versionCode());
            assertThat(concurrentPreview.items()).isEmpty();

            assertThat(alertRuleRepository.findByCatalogMetricId(metricId)).singleElement().satisfies(rule -> {
                assertThat(rule.getId()).isEqualTo(before.getId());
                assertThat(rule.getThreshold()).isEqualTo(0.06);
                assertThat(rule.getCatalogVersion()).isEqualTo(active.versionCode());
                assertThat(rule.getThresholdTier()).isEqualTo(AlertRule.ThresholdTier.RISK);
                assertThat(rule.getVersion()).isEqualTo(before.getVersion() + 1);
            });
        } finally {
            allowCommit.countDown();
            workers.shutdown();
            try {
                assertThat(workers.awaitTermination(25, TimeUnit.SECONDS)).isTrue();
            } finally {
                workers.shutdownNow();
                reset(syncTarget);
            }
        }
    }

    private void updateDraftThreshold(String metricId, String field, String value) {
        MetricCatalogDocument current = dictionary.getDraft(metricId);
        Map<String, Object> payload = new LinkedHashMap<>(current.payload());
        payload.put(field, value);
        dictionary.updateDraft(metricId, new MetricCatalogDocument(
                current.metricId(), current.dimension(), current.subDimension(), current.dataSource(),
                current.implementationMethod(), current.collection(), current.businessPriority(),
                current.implementationPriority(), current.implementationStatus(), current.displayName(), payload),
                catalogStore.draftVersion().revision());
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void riskOnlyPublicationSynchronizesTheRuleAndPersistsItsCatalogVersion() throws Exception {
        String metricId = "QLT-011";
        alertCatalogSync.syncFromCatalog(alertCatalogSync.previewFromCatalog().previewRevision());
        AlertRule before = alertRuleRepository.findByCatalogMetricId(metricId).get(0);
        assertThat(before.getThreshold()).isEqualTo(0.08);
        assertThat(before.getThresholdTier()).isEqualTo(AlertRule.ThresholdTier.RISK);
        assertThat(before.getSeverity()).isEqualTo("CRITICAL");
        assertThat(dictionary.getDraft(metricId).payload())
                .containsEntry("targetStatus", "ACTIVE")
                .containsEntry("warningThreshold", "5%")
                .containsEntry("riskThreshold", "8%");

        updateDraftThreshold(metricId, "riskThreshold", "5%");
        MockHttpSession admin = login(createUser("SUPER_ADMIN"), password);
        CsrfToken adminCsrf = csrf(admin);
        var response = mockMvc.perform(post("/api/v1/metric-dictionary/publish").session(admin)
                        .cookie(adminCsrf.cookie()).header(adminCsrf.header(), adminCsrf.token())
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "revision", catalogStore.draftVersion().revision(), "changeSummary", "risk only"))))
                .andExpect(status().isOk()).andReturn();
        var active = catalogStore.activeVersion();
        var result = objectMapper.readTree(response.getResponse().getContentAsString()).path("data");
        assertThat(result.path("alertSync").path("catalogVersion").asText()).isEqualTo(active.versionCode());
        assertThat(result.path("alertSync").path("updated").asInt()).isOne();
        assertThat(catalog.catalogEnvelope().contentSha256()).isEqualTo(active.contentSha256());

        AlertRule after = alertRuleRepository.findById(before.getId()).orElseThrow();
        assertThat(after.getThreshold()).isEqualTo(0.05);
        assertThat(after.getVersion()).isEqualTo(before.getVersion() + 1);
        assertThat(jdbc.queryForObject("SELECT catalog_version FROM alert_rules WHERE id = ?",
                String.class, before.getId())).isEqualTo(active.versionCode());
        var readback = mockMvc.perform(get("/api/v1/alerts/rules/" + after.getId()).session(admin))
                .andExpect(status().isOk()).andReturn();
        var dto = objectMapper.readTree(readback.getResponse().getContentAsString()).path("data");
        assertThat(dto.path("threshold").asDouble()).isEqualTo(0.05);
        assertThat(dto.path("severity").asText()).isEqualTo("CRITICAL");
        assertThat(dto.path("thresholdTier").asText()).isEqualTo("RISK");
        assertThat(dto.path("catalogVersion").asText()).isEqualTo(active.versionCode());

        Instant pending = Instant.parse("2026-12-02T05:06:07Z");
        after.setBreachStartedAt(pending);
        alertRuleRepository.saveAndFlush(after);
        updateDraftThreshold(metricId, "warningThreshold", "4%");
        var metadataPublication = dictionary.publishDraft("only the other tier changed", catalogStore.draftVersion().revision());
        assertThat(metadataPublication.alertSync().updatedCount()).isZero();
        assertThat(alertRuleRepository.findById(before.getId()).orElseThrow()).satisfies(rule -> {
            assertThat(rule.getThreshold()).isEqualTo(0.05);
            assertThat(rule.getVersion()).isEqualTo(after.getVersion());
            assertThat(rule.getBreachStartedAt()).isEqualTo(pending);
            assertThat(rule.getCatalogVersion()).isEqualTo(metadataPublication.active().versionCode());
        });
    }

    private void registerSystem(String systemKey, String profile) {
        if (systemRepository.existsById(systemKey)) {
            return;
        }
        var sys = new com.observability.ingest.ObsSystem();
        sys.setSystemKey(systemKey);
        sys.setDisplayName(systemKey);
        sys.setStatus("ACTIVE");
        sys.setMappingProfile(profile);
        sys.setResourceServiceNames("[]");
        sys.setCreatedAt(Instant.now());
        sys.setUpdatedAt(Instant.now());
        systemRepository.saveAndFlush(sys);
    }

    private AuthUser createUser(String roleCode) {
        AuthRole role = roleRepository.findByCode(roleCode).orElseThrow();
        return userRepository.saveAndFlush(AuthUser.builder()
                .username("user-" + roleCode.toLowerCase() + "-" + UUID.randomUUID())
                .displayName(roleCode)
                .enabled(true)
                .mustChangePassword(false)
                .passwordHash(passwordEncoder.encode(password))
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .roles(Set.of(role))
                .build());
    }

    private MockHttpSession login(AuthUser user, String rawPassword) throws Exception {
        MockHttpSession session = new MockHttpSession();
        CsrfToken context = csrf(session);
        mockMvc.perform(post("/api/v1/auth/login").session(session)
                        .cookie(context.cookie()).header(context.header(), context.token())
                        .contentType("application/x-www-form-urlencoded")
                        .param("username", user.getUsername())
                        .param("password", rawPassword))
                .andExpect(status().isOk());
        return session;
    }

    private CsrfToken csrf(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk()).andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
        Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
        if (cookie == null) {
            cookie = new Cookie("XSRF-TOKEN", data.path("token").asText());
        }
        return new CsrfToken(cookie, data.path("headerName").asText(), data.path("token").asText());
    }

    private record CsrfToken(Cookie cookie, String header, String token) {}
}
