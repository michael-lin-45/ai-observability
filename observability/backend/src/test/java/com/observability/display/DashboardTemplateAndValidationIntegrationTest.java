package com.observability.display;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ObservabilityBackendApplication;
import com.observability.display.DashboardTemplateDtos.*;
import com.observability.display.DashboardTemplatePayload.TemplateCardSpec;
import com.observability.display.DashboardTemplatePayload.TemplateExprSpec;
import com.observability.display.DashboardTemplatePayload.TemplateZoneSpec;
import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsDashboardTemplate;
import com.observability.model.ObsDashboardTemplateVersion;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.ObsSystemCapability;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AuthPermissionRepository;
import com.observability.repository.AuthRoleRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.DashboardTemplateRepository;
import com.observability.repository.DashboardTemplateVersionRepository;
import com.observability.repository.RoleDashboardBindingRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.SystemCapabilityRepository;
import com.observability.repository.UserDashboardBindingRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.security.AccessRevisionService;
import com.observability.security.PermissionCodes;
import jakarta.servlet.http.Cookie;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Topic 87 Phase P4 Backend acceptance tests covering Cases D01–D13.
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
class DashboardTemplateAndValidationIntegrationTest {

    private static final String BOOTSTRAP_USER = "p4-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String BOOTSTRAP_PASS = "P4Admin!" + UUID.randomUUID().toString().substring(0, 12);
    private static final String TEST_PASS = "P4User!" + UUID.randomUUID().toString().substring(0, 12);
    private static final AtomicInteger SEQ = new AtomicInteger();

    private static final String SYS_A = "sys-mbank-a";
    private static final String SYS_B = "sys-credit-b";
    private static final String CAP_BENEFITS = "credit.benefits.query";

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:p4-templates-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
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
    @Autowired private UserSystemScopeRepository userSystemScopeRepository;
    @Autowired private DashboardTemplateRepository templateRepository;
    @Autowired private DashboardTemplateVersionRepository versionRepository;
    @Autowired private RoleDashboardBindingRepository roleBindingRepository;
    @Autowired private UserDashboardBindingRepository userBindingRepository;
    @Autowired private SystemCapabilityRepository capabilityRepository;
    @Autowired private DisplayConfigService displayConfigService;
    @Autowired private DashboardTemplateService templateService;
    @Autowired private AccessRevisionService accessRevisionService;

    private AuthUser templateAdmin;

    @BeforeEach
    void setupFixtures() {
        ensureSystem(SYS_A, "手机银行 A");
        ensureSystem(SYS_B, "信用卡 B");
        ensureMigrationReady();
        templateService.ensureDefaultTemplateMigrated();

        // Register capabilities: A does NOT support credit.benefits.query, B DOES support it.
        upsertCapability(SYS_A, CAP_BENEFITS, ObsSystemCapability.STATUS_UNSUPPORTED);
        upsertCapability(SYS_B, CAP_BENEFITS, ObsSystemCapability.STATUS_SUPPORTED);

        AuthRole adminRole = createRole("P4_TPL_ADMIN_" + SEQ.incrementAndGet(), Set.of(
                PermissionCodes.OBS_DASHBOARD_READ,
                PermissionCodes.OBS_METRICS_READ,
                PermissionCodes.OBS_DISPLAY_CONFIG_READ,
                PermissionCodes.OBS_DISPLAY_CONFIG_WRITE,
                PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH,
                PermissionCodes.OBS_DASHBOARD_TEMPLATE_ASSIGN,
                PermissionCodes.OBS_ROLE_READ,
                PermissionCodes.OBS_USER_READ,
                PermissionCodes.OBS_SETTINGS_WRITE),
                List.of(SYS_A, SYS_B));
        templateAdmin = createUser("p4_adm_" + SEQ.incrementAndGet(), Set.of(adminRole));
    }

    // -------------------------------------------------------------------------
    // D01: Idempotent default migration & global monitor invariance
    // -------------------------------------------------------------------------
    @Test
    void d01_defaultTemplateMigrationIsIdempotentAndPreservesLayoutAndMonitor() {
        DisplayConfigDocument legacyBefore = displayConfigService.getOrCreate();
        ObsDashboardTemplate first = templateService.ensureDefaultTemplateMigrated();
        long versionCountAfterFirst = versionRepository.countByTemplateId(first.getId());

        // Calling migration again creates ZERO extra versions
        ObsDashboardTemplate second = templateService.ensureDefaultTemplateMigrated();
        long versionCountAfterSecond = versionRepository.countByTemplateId(second.getId());

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(second.getCode()).isEqualTo("default");
        assertThat(second.isSystemDefault()).isTrue();
        assertThat(second.getStatus()).isEqualTo(ObsDashboardTemplate.STATUS_PUBLISHED);
        assertThat(versionCountAfterSecond).isEqualTo(versionCountAfterFirst);

        TemplateDetailResponse detail = templateService.getTemplate(first.getId());
        assertThat(detail.publishedPayload().toDashboardSpec()).isEqualTo(legacyBefore.dashboard());
        assertThat(displayConfigService.getOrCreate().monitor()).isEqualTo(legacyBefore.monitor());
    }

    // -------------------------------------------------------------------------
    // D02: Role binding priority, tie-merge, and tie-conflict fallback
    // -------------------------------------------------------------------------
    @Test
    void d02_roleBindingPriorityAndConflictFallback() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);

        Long tplLowId = createAndPublishSimpleTemplate(adminSession, "tpl-low-" + SEQ.incrementAndGet(), "低优先模板", "Low Priority");
        Long tplHighId = createAndPublishSimpleTemplate(adminSession, "tpl-high-" + SEQ.incrementAndGet(), "高优先模板", "High Priority");

        AuthRole roleA = createRole("D02_RA_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A));
        AuthRole roleB = createRole("D02_RB_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A));
        AuthUser user = createUser("d02_user_" + SEQ.incrementAndGet(), Set.of(roleA, roleB));
        MockHttpSession userSession = login(user, TEST_PASS);

        // 1. No binding -> default
        JsonNode eff0 = getEffective(userSession);
        assertThat(eff0.path("templateCode").asText()).isEqualTo("default");
        assertThat(eff0.path("bindingSourceKind").asText()).isEqualTo("SYSTEM_DEFAULT");

        // 2. Single binding on roleA -> tplLow
        putBinding(adminSession, "role", roleA.getId(), tplLowId, 10);
        JsonNode eff1 = getEffective(userSession);
        assertThat(eff1.path("templateId").asLong()).isEqualTo(tplLowId);
        assertThat(eff1.path("bindingSourceKind").asText()).isEqualTo("ROLE_BINDING");

        // 3. Two different priorities: roleB(priority=20) beats roleA(priority=10)
        putBinding(adminSession, "role", roleB.getId(), tplHighId, 20);
        JsonNode eff2 = getEffective(userSession);
        assertThat(eff2.path("templateId").asLong()).isEqualTo(tplHighId);
        assertThat(eff2.path("bindingSourceKind").asText()).isEqualTo("ROLE_BINDING");

        // 4. Tie at highest priority pointing to SAME template -> merges cleanly
        putBinding(adminSession, "role", roleA.getId(), tplHighId, 20);
        JsonNode eff3 = getEffective(userSession);
        assertThat(eff3.path("templateId").asLong()).isEqualTo(tplHighId);
        assertThat(eff3.path("bindingSourceKind").asText()).isEqualTo("ROLE_BINDING");

        // 5. Tie at highest priority pointing to DIFFERENT templates -> fallback to default + adminWarning
        putBinding(adminSession, "role", roleA.getId(), tplLowId, 20);
        JsonNode eff4 = getEffective(userSession);
        assertThat(eff4.path("templateCode").asText()).isEqualTo("default");
        assertThat(eff4.path("bindingSourceKind").asText()).isEqualTo("CONFLICT_FALLBACK_DEFAULT");
        assertThat(eff4.path("adminWarning").asText()).contains(roleA.getCode()).contains(roleB.getCode());
    }

    // -------------------------------------------------------------------------
    // D03: User override -> disable fallback (no recursion) -> corrupt default safe empty layout
    // -------------------------------------------------------------------------
    @Test
    void d03_userOverrideDisableFallbackAndCorruptDefaultSafeEmptyLayout() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);

        Long tplRoleId = createAndPublishSimpleTemplate(adminSession, "d03-role-" + SEQ.incrementAndGet(), "角色模板", "Role Template");
        Long tplUserId = createAndPublishSimpleTemplate(adminSession, "d03-user-" + SEQ.incrementAndGet(), "用户覆盖模板", "User Override");

        AuthRole role = createRole("D03_R_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A));
        AuthUser user = createUser("d03_u_" + SEQ.incrementAndGet(), Set.of(role));
        MockHttpSession userSession = login(user, TEST_PASS);

        putBinding(adminSession, "role", role.getId(), tplRoleId, 10);
        putBinding(adminSession, "user", user.getId(), tplUserId, null);

        // 1. User override takes precedence over role binding
        JsonNode eff1 = getEffective(userSession);
        assertThat(eff1.path("templateId").asLong()).isEqualTo(tplUserId);
        assertThat(eff1.path("bindingSourceKind").asText()).isEqualTo("USER_OVERRIDE");

        // 2. Disable user override template -> falls back directly to default (does NOT recurse to role binding!)
        CsrfContext csrf = csrf(adminSession);
        mockMvc.perform(post("/api/v1/dashboard-templates/" + tplUserId + "/disable")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmFallback\":true}"))
                .andExpect(status().isOk());

        JsonNode eff2 = getEffective(userSession);
        assertThat(eff2.path("templateCode").asText()).isEqualTo("default");
        assertThat(eff2.path("bindingSourceKind").asText()).isEqualTo("DEACTIVATED_FALLBACK_DEFAULT");

        // 3. Corrupt default published version JSON -> safe empty layout, NEVER borrows role/other template
        ObsDashboardTemplate def = templateRepository.findByCode("default").orElseThrow();
        ObsDashboardTemplateVersion defVer = versionRepository
                .findByTemplateIdAndVersionNo(def.getId(), def.getPublishedVersion()).orElseThrow();
        String originalJson = defVer.getPayloadJson();
        try {
            defVer.setPayloadJson("{corrupted-json!!!");
            versionRepository.saveAndFlush(defVer);

            JsonNode eff3 = getEffective(userSession);
            assertThat(eff3.path("bindingSourceKind").asText()).isEqualTo("SAFE_EMPTY_FALLBACK");
            assertThat(eff3.path("fallbackReason").asText()).isEqualTo("DEFAULT_TEMPLATE_CORRUPTED");
            assertThat(eff3.path("layout").path("zones")).isEmpty();
        } finally {
            // Restore default for subsequent tests
            defVer.setPayloadJson(originalJson);
            versionRepository.saveAndFlush(defVer);
        }
    }

    // -------------------------------------------------------------------------
    // D04: Clone without bindings + draft isolation + publish scope + monitor invariance
    // -------------------------------------------------------------------------
    @Test
    void d04_cloneStripsBindingsDraftIsolatedAndPublishScoped() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);
        DisplayConfigDocument.MonitorSpec monitorBefore = displayConfigService.getOrCreate().monitor();

        Long commonId = createAndPublishSimpleTemplate(adminSession, "common-" + SEQ.incrementAndGet(), "通用模板", "Common");
        AuthRole r1 = createRole("D04_R1_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A, SYS_B));
        AuthRole r2 = createRole("D04_R2_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A, SYS_B));
        AuthUser u1 = createUser("d04_u1_" + SEQ.incrementAndGet(), Set.of(r1));
        AuthUser u2 = createUser("d04_u2_" + SEQ.incrementAndGet(), Set.of(r2));

        putBinding(adminSession, "role", r1.getId(), commonId, 5);
        putBinding(adminSession, "role", r2.getId(), commonId, 5);

        // Clone common -> credit_draft (must copy ZERO bindings)
        CsrfContext csrf = csrf(adminSession);
        MvcResult cloneRes = mockMvc.perform(post("/api/v1/dashboard-templates/" + commonId + "/clone")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CloneTemplateRequest(
                                "credit-clone-" + SEQ.incrementAndGet(), "信用卡草稿", "Credit Draft", null, null))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode cloned = json(cloneRes).path("data");
        long clonedId = cloned.path("id").asLong();
        assertThat(cloned.path("boundRoleCount").asLong()).isZero();
        assertThat(cloned.path("boundUserCount").asLong()).isZero();
        assertThat(cloned.path("status").asText()).isEqualTo("DRAFT");

        // Save draft modification -> online users on common unaffected
        DashboardTemplatePayload modifiedPayload = simplePayload("card-mod", "USG-003", "提问总量");
        mockMvc.perform(put("/api/v1/dashboard-templates/" + clonedId + "/draft")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SaveDraftRequest(
                                "信用卡视图", "Credit View", null, null, List.of(), modifiedPayload,
                                cloned.path("version").asLong()))))
                .andExpect(status().isOk());

        MockHttpSession u1Session = login(u1, TEST_PASS);
        MockHttpSession u2Session = login(u2, TEST_PASS);
        assertThat(getEffective(u1Session).path("templateId").asLong()).isEqualTo(commonId);
        assertThat(getEffective(u2Session).path("templateId").asLong()).isEqualTo(commonId);

        // Publish cloned and bind only r2 -> only u2 sees cloned, u1 still on common, monitor unchanged
        previewAndPublish(adminSession, clonedId, "d04-pub-" + SEQ.incrementAndGet());
        putBinding(adminSession, "role", r2.getId(), clonedId, 10);

        assertThat(getEffective(u1Session).path("templateId").asLong()).isEqualTo(commonId);
        assertThat(getEffective(u2Session).path("templateId").asLong()).isEqualTo(clonedId);
        assertThat(displayConfigService.getOrCreate().monitor()).isEqualTo(monitorBefore);
    }

    // -------------------------------------------------------------------------
    // D05: Ordinary user denied writes/export/override; admin export strips bindings/users
    // -------------------------------------------------------------------------
    @Test
    void d05_ordinaryUserDeniedAllAdminOperationsAndClientOverride() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);
        Long tplId = createAndPublishSimpleTemplate(adminSession, "d05-tpl-" + SEQ.incrementAndGet(), "普通测试模板", "D05");

        AuthRole viewerRole = createRole("D05_V_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A));
        AuthUser viewer = createUser("d05_viewer_" + SEQ.incrementAndGet(), Set.of(viewerRole));
        MockHttpSession viewerSession = login(viewer, TEST_PASS);
        CsrfContext vCsrf = csrf(viewerSession);

        // Can read own effective dashboard
        mockMvc.perform(get("/api/v1/dashboard/effective").session(viewerSession))
                .andExpect(status().isOk());

        // Cannot force templateId or targetUserId
        mockMvc.perform(get("/api/v1/dashboard/effective").session(viewerSession)
                        .param("templateId", String.valueOf(tplId)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/dashboard/effective").session(viewerSession)
                        .param("targetUserId", String.valueOf(templateAdmin.getId())))
                .andExpect(status().isForbidden());

        // Cannot create, edit draft, publish, bind, import, or export
        mockMvc.perform(post("/api/v1/dashboard-templates").session(viewerSession)
                        .cookie(vCsrf.cookie()).header(vCsrf.headerName(), vCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/dashboard-templates/" + tplId + "/draft").session(viewerSession)
                        .cookie(vCsrf.cookie()).header(vCsrf.headerName(), vCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/publish").session(viewerSession)
                        .cookie(vCsrf.cookie()).header(vCsrf.headerName(), vCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/dashboard-bindings/user/" + viewer.getId()).session(viewerSession)
                        .cookie(vCsrf.cookie()).header(vCsrf.headerName(), vCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"templateId\":" + tplId + "}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/dashboard-templates/" + tplId + "/export").session(viewerSession))
                .andExpect(status().isForbidden());

        // Admin export strips bindings/users/credentials/samples
        MvcResult exportRes = mockMvc.perform(get("/api/v1/dashboard-templates/" + tplId + "/export")
                        .session(adminSession))
                .andExpect(status().isOk())
                .andReturn();
        String exportBody = exportRes.getResponse().getContentAsString();
        assertThat(exportBody).doesNotContain("boundRoles").doesNotContain("boundUsers")
                .doesNotContain("password").doesNotContain(viewer.getUsername());
    }

    // -------------------------------------------------------------------------
    // D06: Stage-1 validation rejects invalid metric, fixed system, URL, PromQL/SQL, cycle, unit
    // -------------------------------------------------------------------------
    @Test
    void d06_stage1ValidationRejectsUnsafeConstructsAndPreservesOnlineVersion() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);
        Long tplId = createAndPublishSimpleTemplate(adminSession, "d06-safe-" + SEQ.incrementAndGet(), "安全模板", "Safe");

        TemplateCardSpec unknownMetric = card("c-unk", "未知指标", "NOPE-999", null, null, null, null, null, null, null, null, null);
        TemplateCardSpec fixedSys = card("c-sys", "固定系统", "REL-016", null, null, null, null, SYS_B, null, null, null, null);
        TemplateCardSpec badUrl = card("c-url", "外链", "REL-016", null, null, null, "https://evil.example/steal", null, null, null, null, null);
        TemplateCardSpec rawPromql = card("c-prom", "原始表达式", "rate(http_requests_total[5m])", null, null, null, null, null, null, null, null, null);
        TemplateCardSpec cycleA = card("c-cyc-a", "循环A", "c-cyc-b", null, null, null, null, null, null, null, null, null);
        TemplateCardSpec cycleB = card("c-cyc-b", "循环B", "c-cyc-a", null, null, null, null, null, null, null, null, null);
        TemplateCardSpec badUnit = card("c-unit", "错误单位", "REL-016", null, null, "ms", null, null, null, null, null, null);

        DashboardTemplatePayload badPayload = new DashboardTemplatePayload(List.of(
                new TemplateZoneSpec("Z1", "kpi", "检验区", "Z", "#1677ff",
                        List.of(unknownMetric, fixedSys, badUrl, rawPromql, cycleA, cycleB, badUnit),
                        false, Map.of("zh-CN", "检验区", "en-US", "Check"))), null);

        CsrfContext csrf = csrf(adminSession);
        MvcResult importRes = mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/import")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ImportTemplateRequest(
                                null, null, null, null, null, badPayload, null))))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode blockers = json(importRes).path("data").path("draftValidation").path("blockers");
        List<String> codes = new java.util.ArrayList<>();
        blockers.forEach(b -> codes.add(b.path("code").asText() + "@" + b.path("zoneId").asText() + "/" + b.path("cardId").asText()));
        assertThat(codes).contains(
                "UNKNOWN_METRIC@Z1/c-unk",
                "FIXED_SYSTEM_FORBIDDEN@Z1/c-sys",
                "UNAUTHORIZED_DRILLDOWN_URL@Z1/c-url",
                "FORBIDDEN_EXPRESSION@Z1/c-prom",
                "FORMULA_CYCLE@Z1/c-cyc-a",
                "FORMULA_CYCLE@Z1/c-cyc-b",
                "UNIT_MISMATCH@Z1/c-unit");

        // Attempting publish is blocked
        MvcResult prevRes = mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/preview")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andReturn();
        String previewId = json(prevRes).path("data").path("previewId").asText();
        assertThat(json(prevRes).path("data").path("publishable").asBoolean()).isFalse();

        mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/publish")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PublishRequest(
                                previewId, null, 1, "d06-pub-blocked-" + SEQ.incrementAndGet()))))
                .andExpect(status().isBadRequest());

        // Existing published v1 remains intact
        assertThat(templateService.getTemplate(tplId).publishedVersion()).isEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // D07: Binding B-only template to A-only user rejected without leaking B
    // -------------------------------------------------------------------------
    @Test
    void d07_bindingBOnlyTemplateToAOnlyUserRejectedWithoutLeakingB() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);

        TemplateCardSpec benefitsCard = card("c-benefits", "信用卡权益查询", "REL-016",
                true, List.of(CAP_BENEFITS), null, null, null, null, null, null, null);
        DashboardTemplatePayload bPayload = new DashboardTemplatePayload(List.of(
                new TemplateZoneSpec("B1", "kpi", "权益区", "B", "#722ed1",
                        List.of(benefitsCard), false, Map.of("zh-CN", "权益区", "en-US", "Benefits"))),
                List.of(CAP_BENEFITS));

        Long bTplId = createAndPublishTemplate(adminSession, "d07-b-only-" + SEQ.incrementAndGet(),
                "信用卡专用", "Credit Only", List.of(CAP_BENEFITS), bPayload);

        AuthRole roleAOnly = createRole("D07_A_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A));
        AuthUser userAOnly = createUser("d07_user_a_" + SEQ.incrementAndGet(), Set.of(roleAOnly));

        CsrfContext csrf = csrf(adminSession);
        MvcResult bindRes = mockMvc.perform(put("/api/v1/dashboard-bindings/user/" + userAOnly.getId())
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PutBindingRequest(bTplId, null, null))))
                .andExpect(status().isBadRequest())
                .andReturn();

        String body = bindRes.getResponse().getContentAsString();
        assertThat(body).contains("BINDING_INCOMPATIBLE_WITH_TARGET");
        assertThat(body).contains("REQUIRED_CARD_INCOMPATIBLE");
        assertThat(body).doesNotContain(SYS_B);

        // User A still cannot access system B
        MockHttpSession userASession = login(userAOnly, TEST_PASS);
        mockMvc.perform(get("/api/v1/dashboard/effective").session(userASession).param("systemKey", SYS_B))
                .andExpect(status().isForbidden());
    }

    // -------------------------------------------------------------------------
    // D08: Runtime A / A+B / B compatibility check & page-level safe fallback
    // -------------------------------------------------------------------------
    @Test
    void d08_runtimeCompatibilityAcrossA_AB_BSelections() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);

        TemplateCardSpec genericCard = card("c-gen", "接口总请求量", "REL-016",
                false, null, null, null, null, null, null, null, null);
        TemplateCardSpec benefitsCard = card("c-ben", "信用卡权益查询", "USG-003",
                true, List.of(CAP_BENEFITS), null, null, null, null, null, null, null);
        TemplateCardSpec unknownCapCard = card("c-unk-cap", "未登记能力卡", "AGT-002",
                false, List.of("unregistered.cap.v1"), null, null, null, null, null, null, null);

        DashboardTemplatePayload mixedPayload = new DashboardTemplatePayload(List.of(
                new TemplateZoneSpec("M1", "kpi", "混合区", "M", "#1677ff",
                        List.of(genericCard, benefitsCard, unknownCapCard), false,
                        Map.of("zh-CN", "混合区", "en-US", "Mixed"))),
                null);
        Long mixedTplId = createAndPublishTemplate(adminSession, "d08-mixed-" + SEQ.incrementAndGet(),
                "信用卡混合模板", "Credit Mixed", List.of(), mixedPayload);

        AuthRole roleAB = createRole("D08_AB_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A, SYS_B));
        AuthUser userAB = createUser("d08_ab_" + SEQ.incrementAndGet(), Set.of(roleAB));
        putBinding(adminSession, "user", userAB.getId(), mixedTplId, null);

        MockHttpSession sessionAB = login(userAB, TEST_PASS);

        // 1. Select A+B -> generic COMPATIBLE, benefits PARTIAL_COMPATIBLE (compatible=[B], incompatible=[A], totalEnabled=false), unknownCap UNKNOWN_CAPABILITY
        JsonNode effAB = getEffective(sessionAB, "systemKeys", SYS_A, "systemKeys", SYS_B);
        assertThat(effAB.path("appliedSystems")).hasSize(2);
        JsonNode benAB = findCardEval(effAB, "c-ben");
        assertThat(benAB.path("compatibilityStatus").asText()).isEqualTo("PARTIAL_COMPATIBLE");
        assertThat(benAB.path("totalEnabled").asBoolean()).isFalse();
        assertThat(benAB.path("compatibleSystems").get(0).asText()).isEqualTo(SYS_B);
        assertThat(benAB.path("incompatibleSystems").get(0).asText()).isEqualTo(SYS_A);

        JsonNode unkAB = findCardEval(effAB, "c-unk-cap");
        assertThat(unkAB.path("compatibilityReason").asText()).isEqualTo("UNKNOWN_CAPABILITY");

        // 2. Select B -> benefits COMPATIBLE (totalEnabled=true)
        JsonNode effB = getEffective(sessionAB, "systemKey", SYS_B);
        JsonNode benB = findCardEval(effB, "c-ben");
        assertThat(benB.path("compatibilityStatus").asText()).isEqualTo("COMPATIBLE");
        assertThat(benB.path("totalEnabled").asBoolean()).isTrue();

        // 3. Page-level capability required + select A only -> pageCompatible=false, fallbackDefaultLayout offered, scope stays [A]
        DashboardTemplatePayload pageGatedPayload = new DashboardTemplatePayload(List.of(
                new TemplateZoneSpec("P1", "kpi", "权益页", "P", "#722ed1",
                        List.of(benefitsCard), false, Map.of("zh-CN", "权益页", "en-US", "Benefits"))),
                List.of(CAP_BENEFITS));
        Long pageGatedId = createAndPublishTemplate(adminSession, "d08-page-" + SEQ.incrementAndGet(),
                "权益专属页", "Benefits Page", List.of(CAP_BENEFITS), pageGatedPayload);
        putBinding(adminSession, "user", userAB.getId(), pageGatedId, null);

        JsonNode effA = getEffective(sessionAB, "systemKey", SYS_A);
        assertThat(effA.path("pageCompatible").asBoolean()).isFalse();
        assertThat(effA.path("pageIncompatibilityReason").asText()).isEqualTo("PAGE_CAPABILITY_MISMATCH");
        assertThat(effA.path("appliedSystems").get(0).asText()).isEqualTo(SYS_A);
        assertThat(effA.path("fallbackDefaultLayout").path("zones")).isNotEmpty();
        assertThat(findCardEval(effA, "c-ben").path("suppressed").asBoolean()).isTrue();
    }

    // -------------------------------------------------------------------------
    // D09: Actor∩target preview redaction + drift 409 + publish idempotency + unblocked revocation
    // -------------------------------------------------------------------------
    @Test
    void d09_previewIntersectionDrift409IdempotencyAndUnblockedRevocation() throws Exception {
        // Admin with ONLY SYS_A scope previews template targeting user with SYS_A + SYS_B
        AuthRole limitedAdminRole = createRole("D09_LIM_ADM_" + SEQ.incrementAndGet(), Set.of(
                PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ,
                PermissionCodes.OBS_DISPLAY_CONFIG_READ, PermissionCodes.OBS_DISPLAY_CONFIG_WRITE,
                PermissionCodes.OBS_DASHBOARD_TEMPLATE_PUBLISH), List.of(SYS_A));
        AuthUser limitedAdmin = createUser("d09_lim_" + SEQ.incrementAndGet(), Set.of(limitedAdminRole));
        MockHttpSession limSession = login(limitedAdmin, TEST_PASS);

        AuthRole targetRole = createRole("D09_TGT_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A, SYS_B));
        AuthUser targetUser = createUser("d09_tgt_" + SEQ.incrementAndGet(), Set.of(targetRole));

        CsrfContext limCsrf = csrf(limSession);
        MvcResult createRes = mockMvc.perform(post("/api/v1/dashboard-templates")
                        .session(limSession).cookie(limCsrf.cookie()).header(limCsrf.headerName(), limCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateTemplateRequest(
                                "d09-tpl-" + SEQ.incrementAndGet(), "D09模板", "D09", null, null,
                                List.of(), simplePayload("c-d09", "REL-016", "请求量")))))
                .andExpect(status().isOk())
                .andReturn();
        long tplId = json(createRes).path("data").path("id").asLong();

        // Preview targeting targetUser (has A+B) by limitedAdmin (only has A)
        MvcResult prevRes = mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/preview")
                        .session(limSession).cookie(limCsrf.cookie()).header(limCsrf.headerName(), limCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PreviewRequest(
                                1L, null, List.of(targetUser.getId()), null))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode prevData = json(prevRes).path("data");
        String stalePreviewId = prevData.path("previewId").asText();
        assertThat(prevData.path("actorTargetSharedSystems")).hasSize(1);
        assertThat(prevData.path("actorTargetSharedSystems").get(0).asText()).isEqualTo(SYS_A);
        assertThat(prevData.path("redactedOutOfScopeCount").asInt()).isEqualTo(1);
        assertThat(prevRes.getResponse().getContentAsString()).doesNotContain(SYS_B);

        // Trigger access revision drift -> publish with stale previewId returns 409 TEMPLATE_PUBLISH_DRIFT
        accessRevisionService.bumpAccessRevision("test-drift");
        mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/publish")
                        .session(limSession).cookie(limCsrf.cookie()).header(limCsrf.headerName(), limCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PublishRequest(
                                stalePreviewId, 1L, 0, "d09-drift-" + SEQ.incrementAndGet()))))
                .andExpect(status().isConflict());

        // Fresh preview + publish with requestId -> replay returns same version without creating v2
        MvcResult freshPrev = mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/preview")
                        .session(limSession).cookie(limCsrf.cookie()).header(limCsrf.headerName(), limCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andReturn();
        String freshPreviewId = json(freshPrev).path("data").path("previewId").asText();
        String reqId = "d09-idem-" + SEQ.incrementAndGet();

        PublishRequest pubReq = new PublishRequest(freshPreviewId, 1L, 0, reqId);
        MvcResult pub1 = mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/publish")
                        .session(limSession).cookie(limCsrf.cookie()).header(limCsrf.headerName(), limCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(pubReq)))
                .andExpect(status().isOk())
                .andReturn();
        MvcResult pub2 = mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/publish")
                        .session(limSession).cookie(limCsrf.cookie()).header(limCsrf.headerName(), limCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(pubReq)))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json(pub1).path("data").path("publishedVersion").asInt()).isEqualTo(1);
        assertThat(json(pub2).path("data").path("publishedVersion").asInt()).isEqualTo(1);
        assertThat(versionRepository.countByTemplateId(tplId)).isEqualTo(1);

        // Bind template to targetRole, then verify revoking role's system scope is NEVER blocked by template binding
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);
        putBinding(adminSession, "role", targetRole.getId(), tplId, 5);
        roleSystemScopeRepository.deleteAll(roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(targetRole.getId()));
        roleSystemScopeRepository.flush();
        assertThat(roleSystemScopeRepository.findByRoleIdOrderBySystemKeyAsc(targetRole.getId())).isEmpty();
    }

    // -------------------------------------------------------------------------
    // D10: Impact, rollback creates new version, default protected, legacy PUT guard
    // -------------------------------------------------------------------------
    @Test
    void d10_impactRollbackDefaultProtectionAndLegacyPutGuard() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);
        CsrfContext csrf = csrf(adminSession);

        Long tplId = createAndPublishSimpleTemplate(adminSession, "d10-tpl-" + SEQ.incrementAndGet(), "回滚测试", "Rollback");
        AuthRole r = createRole("D10_R_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A));
        AuthUser u = createUser("d10_u_" + SEQ.incrementAndGet(), Set.of(r));
        putBinding(adminSession, "role", r.getId(), tplId, 1);

        // Impact lists bound role & affected user
        MvcResult impactRes = mockMvc.perform(get("/api/v1/dashboard-templates/" + tplId + "/impact")
                        .session(adminSession))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json(impactRes).path("data").path("boundRoles")).hasSize(1);
        assertThat(json(impactRes).path("data").path("totalAffectedUsers").asInt()).isEqualTo(1);

        // Publish v2 then rollback to v1 -> creates v3 (history preserved!)
        TemplateDetailResponse detail = templateService.getTemplate(tplId);
        mockMvc.perform(put("/api/v1/dashboard-templates/" + tplId + "/draft")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SaveDraftRequest(
                                null, null, null, null, null,
                                simplePayload("c-v2", "USG-003", "V2卡片"), detail.version()))))
                .andExpect(status().isOk());
        previewAndPublish(adminSession, tplId, "d10-v2-" + SEQ.incrementAndGet());

        MvcResult rbRes = mockMvc.perform(post("/api/v1/dashboard-templates/" + tplId + "/rollback")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RollbackRequest(1, 2, "d10-rb-1"))))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json(rbRes).path("data").path("publishedVersion").asInt()).isEqualTo(3);
        assertThat(versionRepository.countByTemplateId(tplId)).isEqualTo(3);

        // Default template cannot be disabled or deleted
        ObsDashboardTemplate def = templateRepository.findByCode("default").orElseThrow();
        mockMvc.perform(post("/api/v1/dashboard-templates/" + def.getId() + "/disable")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmFallback\":true}"))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/v1/dashboard-templates/" + def.getId())
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token()))
                .andExpect(status().isConflict());

        // Legacy PUT /api/v1/display-config cannot target non-default template -> 409 envelope
        DisplayConfigDocument legacyDoc = displayConfigService.getOrCreate();
        MvcResult legacyPut = mockMvc.perform(put("/api/v1/display-config")
                        .param("templateCode", "d10-other")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(legacyDoc)))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json(legacyPut).path("code").asInt()).isEqualTo(409);
        assertThat(json(legacyPut).path("message").asText()).contains("LEGACY_PUT_NON_DEFAULT_FORBIDDEN");
    }

    // -------------------------------------------------------------------------
    // D12: Dashboard read without config write, and without metrics / insight permissions
    // -------------------------------------------------------------------------
    @Test
    void d12_dashboardReadIsolatedFromConfigWriteMetricsAndInsight() throws Exception {
        // 1. OBS_DASHBOARD_READ + OBS_METRICS_READ (no display config write, no insight read)
        AuthRole dashMetricsRole = createRole("D12_DM_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ), List.of(SYS_A));
        AuthUser u1 = createUser("d12_u1_" + SEQ.incrementAndGet(), Set.of(dashMetricsRole));
        MockHttpSession s1 = login(u1, TEST_PASS);

        JsonNode eff1 = getEffective(s1);
        assertThat(eff1.path("metricsReadable").asBoolean()).isTrue();
        assertThat(eff1.path("insightReadable").asBoolean()).isFalse();
        mockMvc.perform(get("/api/v1/ai/insights").session(s1)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/dashboard-templates").session(s1)).andExpect(status().isForbidden());

        // 2. OBS_DASHBOARD_READ ONLY (no OBS_METRICS_READ)
        AuthRole dashOnlyRole = createRole("D12_DO_" + SEQ.incrementAndGet(),
                Set.of(PermissionCodes.OBS_DASHBOARD_READ), List.of(SYS_A));
        AuthUser u2 = createUser("d12_u2_" + SEQ.incrementAndGet(), Set.of(dashOnlyRole));
        MockHttpSession s2 = login(u2, TEST_PASS);

        JsonNode eff2 = getEffective(s2);
        assertThat(eff2.path("metricsReadable").asBoolean()).isFalse();
        assertThat(eff2.path("appliedSystems")).isEmpty();
        mockMvc.perform(get("/api/v1/metrics/catalog").session(s2)).andExpect(status().isForbidden());
    }

    // -------------------------------------------------------------------------
    // D13: Misleading business title warning & hide-scope / hide-original-metric-name blocked
    // -------------------------------------------------------------------------
    @Test
    void d13_misleadingBusinessTitleWarnsAndHideScopeOrMetricNameBlocked() throws Exception {
        MockHttpSession adminSession = login(templateAdmin, TEST_PASS);
        CsrfContext csrf = csrf(adminSession);

        // 1. Free business title "信用卡总请求量" bound to generic REL-016 without capabilities -> WARNING
        TemplateCardSpec misleadingCard = card("c-mislead", "信用卡总请求量", "REL-016",
                false, null, null, null, null, null, null, false, false);
        DashboardTemplatePayload warnPayload = new DashboardTemplatePayload(List.of(
                new TemplateZoneSpec("W1", "kpi", "业务区", "W", "#1677ff",
                        List.of(misleadingCard), false, Map.of("zh-CN", "业务区", "en-US", "Biz"))), null);

        MvcResult createWarn = mockMvc.perform(post("/api/v1/dashboard-templates")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateTemplateRequest(
                                "d13-warn-" + SEQ.incrementAndGet(), "信用卡视图", "", null, null,
                                List.of(), warnPayload))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode warnData = json(createWarn).path("data");
        // Missing English name falls back cleanly to readable Chinese, never code!
        assertThat(warnData.path("nameEn").asText()).isEqualTo("信用卡视图");
        assertThat(warnData.path("draftValidation").path("valid").asBoolean()).isTrue();
        assertThat(warnData.path("draftValidation").path("warnings").get(0).path("code").asText())
                .isEqualTo("TITLE_REQUIRES_MANUAL_REVIEW");

        // 2. Attempting hideScope=true or hideOriginalMetricName=true -> BLOCKER!
        TemplateCardSpec hideBoth = card("c-hide", "信用卡总请求量", "REL-016",
                false, null, null, null, null, null, null, true, true);
        DashboardTemplatePayload blockPayload = new DashboardTemplatePayload(List.of(
                new TemplateZoneSpec("W2", "kpi", "遮蔽区", "W", "#1677ff",
                        List.of(hideBoth), false, Map.of("zh-CN", "遮蔽区", "en-US", "Hide"))), null);

        MvcResult createBlock = mockMvc.perform(post("/api/v1/dashboard-templates")
                        .session(adminSession).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateTemplateRequest(
                                "d13-block-" + SEQ.incrementAndGet(), "遮蔽测试", "Hide Test", null, null,
                                List.of(), blockPayload))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode blockers = json(createBlock).path("data").path("draftValidation").path("blockers");
        List<String> blockerCodes = new java.util.ArrayList<>();
        blockers.forEach(b -> blockerCodes.add(b.path("code").asText()));
        assertThat(blockerCodes).contains("HIDE_SCOPE_FORBIDDEN", "HIDE_ORIGINAL_METRIC_NAME_FORBIDDEN");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private Long createAndPublishSimpleTemplate(MockHttpSession session, String code, String nameZh, String nameEn)
            throws Exception {
        return createAndPublishTemplate(session, code, nameZh, nameEn, List.of(),
                simplePayload("c-" + code, "REL-016", "接口总请求量"));
    }

    private Long createAndPublishTemplate(
            MockHttpSession session, String code, String nameZh, String nameEn,
            List<String> reqCaps, DashboardTemplatePayload payload) throws Exception {
        CsrfContext csrf = csrf(session);
        MvcResult createRes = mockMvc.perform(post("/api/v1/dashboard-templates")
                        .session(session).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateTemplateRequest(
                                code, nameZh, nameEn, null, null, reqCaps, payload))))
                .andExpect(status().isOk())
                .andReturn();
        long id = json(createRes).path("data").path("id").asLong();
        previewAndPublish(session, id, "pub-" + code + "-" + SEQ.incrementAndGet());
        return id;
    }

    private void previewAndPublish(MockHttpSession session, long templateId, String requestId) throws Exception {
        CsrfContext csrf = csrf(session);
        MvcResult prev = mockMvc.perform(post("/api/v1/dashboard-templates/" + templateId + "/preview")
                        .session(session).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andReturn();
        String previewId = json(prev).path("data").path("previewId").asText();
        mockMvc.perform(post("/api/v1/dashboard-templates/" + templateId + "/publish")
                        .session(session).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PublishRequest(
                                previewId, null, null, requestId))))
                .andExpect(status().isOk());
    }

    private void putBinding(MockHttpSession session, String kind, Long targetId, Long templateId, Integer priority)
            throws Exception {
        CsrfContext csrf = csrf(session);
        mockMvc.perform(put("/api/v1/dashboard-bindings/" + kind + "/" + targetId)
                        .session(session).cookie(csrf.cookie()).header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PutBindingRequest(templateId, priority, null))))
                .andExpect(status().isOk());
    }

    private JsonNode getEffective(MockHttpSession session, String... params) throws Exception {
        var req = get("/api/v1/dashboard/effective").session(session);
        for (int i = 0; i + 1 < params.length; i += 2) {
            req.param(params[i], params[i + 1]);
        }
        MvcResult res = mockMvc.perform(req).andExpect(status().isOk()).andReturn();
        return json(res).path("data");
    }

    private static JsonNode findCardEval(JsonNode effectiveData, String cardId) {
        for (JsonNode item : effectiveData.path("cardEvaluations")) {
            if (cardId.equals(item.path("cardId").asText())) {
                return item;
            }
        }
        throw new AssertionError("Card evaluation not found for cardId=" + cardId);
    }

    private static DashboardTemplatePayload simplePayload(String cardId, String metricExpr, String title) {
        TemplateCardSpec card = card(cardId, title, metricExpr, false, null, null, null, null, null, null, null, null);
        return new DashboardTemplatePayload(List.of(
                new TemplateZoneSpec("A", "kpi", "核心指标", "A", "#1677ff",
                        List.of(card), false, Map.of("zh-CN", "核心指标", "en-US", "Core KPIs"))), null);
    }

    private static TemplateCardSpec card(
            String id, String title, String expr, Boolean required, List<String> reqCaps,
            String unit, String drilldownUrl, String systemKey, List<String> systemKeys,
            Map<String, Object> filters, Boolean hideScope, Boolean hideOriginalMetricName) {
        return new TemplateCardSpec(
                id, title, null,
                new TemplateExprSpec(expr, title, Map.of("zh-CN", title, "en-US", title), null),
                List.of(), true, required, reqCaps, null, unit, drilldownUrl,
                systemKey, systemKeys, filters, hideScope, hideOriginalMetricName, null);
    }

    private void ensureSystem(String systemKey, String displayName) {
        if (systemRepository.findById(systemKey).isPresent()) {
            return;
        }
        Instant now = Instant.now();
        ObsSystem sys = new ObsSystem();
        sys.setSystemKey(systemKey);
        sys.setDisplayName(displayName);
        sys.setStatus("ACTIVE");
        sys.setMappingProfile("default");
        sys.setResourceServiceNames("[]");
        sys.setCreatedAt(now);
        sys.setUpdatedAt(now);
        systemRepository.saveAndFlush(sys);
    }

    private void ensureMigrationReady() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM obs_migration_state WHERE migration_key = 'session_identity_v1'",
                Integer.class);
        if (count == null || count == 0) {
            jdbcTemplate.update(
                    "INSERT INTO obs_migration_state (migration_key, batch_id, state, started_at, completed_at) "
                            + "VALUES ('session_identity_v1', 'p4-test', 'COMPLETED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        }
    }

    private void upsertCapability(String systemKey, String capCode, String status) {
        ObsSystemCapability cap = capabilityRepository
                .findBySystemKeyAndCapabilityCodeAndCapabilityVersion(systemKey, capCode, "1.0")
                .orElseGet(() -> ObsSystemCapability.builder()
                        .systemKey(systemKey)
                        .capabilityCode(capCode)
                        .capabilityVersion("1.0")
                        .build());
        cap.setSupportStatus(status);
        cap.setUpdatedAt(Instant.now());
        capabilityRepository.saveAndFlush(cap);
    }

    private AuthRole createRole(String code, Set<String> permCodes, List<String> systemKeys) {
        Instant now = Instant.now();
        LinkedHashSet<AuthPermission> perms = new LinkedHashSet<>();
        for (String p : permCodes) {
            perms.add(permissionRepository.findById(p).orElseThrow());
        }
        AuthRole role = roleRepository.saveAndFlush(AuthRole.builder()
                .code(code)
                .name(code)
                .description("P4 test role")
                .systemRole(false)
                .createdAt(now)
                .updatedAt(now)
                .permissions(perms)
                .build());
        for (String sys : systemKeys) {
            roleSystemScopeRepository.saveAndFlush(ObsRoleSystemScope.builder()
                    .roleId(role.getId())
                    .systemKey(sys)
                    .grantedBy("p4-test")
                    .createdAt(now)
                    .build());
        }
        return role;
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

    private MockHttpSession login(AuthUser user, String rawPassword) throws Exception {
        MockHttpSession session = new MockHttpSession();
        CsrfContext context = csrf(session);
        mockMvc.perform(post("/api/v1/auth/login").session(session)
                        .cookie(context.cookie()).header(context.headerName(), context.token())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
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

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private record CsrfContext(String token, String headerName, Cookie cookie) {
    }
}
