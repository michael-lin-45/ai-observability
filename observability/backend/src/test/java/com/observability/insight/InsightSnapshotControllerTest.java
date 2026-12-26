package com.observability.insight;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.AuthPermission;
import com.observability.model.InsightFindingAudit;
import com.observability.repository.InsightFindingAuditRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import com.observability.security.SystemScopeView;
import com.observability.service.MetricsQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;

/**
 * v2 只读接口的 **HTTP 层契约**（设计 39 §4.1）。
 *
 * 为什么单独写这一层：服务层用例（{@link InsightSnapshotServiceTest}）保证不了
 * 「浏览器实际拿到的封套长什么样」—— 路由拼错、`range` 默认值写错、非法 `range`
 * 返回 500 而不是 400、`ApiResponse` 没包 `data`，都会让前端静默拿不到数据。
 *
 * 用 standalone MockMvc（不起 Spring 上下文）以保持可重复执行、可进 CI。
 */
class InsightSnapshotControllerTest {

    private static final Instant NOW = Instant.parse("2026-09-17T06:13:00Z");

    private MockMvc mockMvc;
    private BackendMetricCatalog catalog;
    private InsightRuleRegistry rules;
    private SystemScopeService scopeService;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        rules = new InsightRuleRegistry();
        MetricsQueryService metrics = mock(MetricsQueryService.class);
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, new MetricQueryResult(
                    query.metricId(), query.canonicalName(), query.window(),
                    List.of(new MetricPoint(query.to(), 1_200.0, 40.0, null,
                            null, 1_200.0, null, Map.of("result", "completed"))),
                    MetricDataStatus.FRESH, query.to(), 30, "prometheus")));
            return results;
        });
        // B1-R03：范围一律服务端解析 —— mock 单系统授权，standalone 层验证 HTTP 契约。
        scopeService = mock(SystemScopeService.class);
        CurrentUserPrincipal principal = CurrentUserPrincipal.from(AuthUser.builder()
                .id(7L).username("ops-real")
                .roles(java.util.Set.of(AuthRole.builder().code("OBS_ADMIN").name("OBS_ADMIN").build()))
                .build());
        when(scopeService.requireReadableSystems(org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any(CurrentUserPrincipal.class)))
                .thenReturn(List.of("L1-Manager"));
        when(scopeService.requireReadableSystems(org.mockito.ArgumentMatchers.eq("L1-Manager"), org.mockito.ArgumentMatchers.any(CurrentUserPrincipal.class)))
                .thenReturn(List.of("L1-Manager"));
        when(scopeService.snapshot(org.mockito.ArgumentMatchers.any(CurrentUserPrincipal.class)))
                .thenReturn(new SystemScopeView(List.of("L1-Manager"), "authv-ctl"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        InsightSnapshotService service = new InsightSnapshotService(catalog, metrics, rules);
        mockMvc = MockMvcBuilders
                .standaloneSetup(new InsightSnapshotController(service, rules, auditService(scopeService), scopeService))
                // @AuthenticationPrincipal 由 SecurityContextHolder 解析（standalone 默认不带）
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void failureTraceLinksRequireTraceReadWithoutMutatingTheSharedSnapshot() throws Exception {
        InsightSnapshotService service = mock(InsightSnapshotService.class);
        String traceId = "a".repeat(32);
        var failure = new InsightActivity.FailedInvocation("L1-Manager", "RAG", "RAG:retrieve", List.of(traceId));
        when(service.tab(anyString(), anyString(), any(), any(InsightScopeContext.class)))
                .thenReturn(Map.of("observations", Map.of("calls", List.of(), "failureTraces", List.of(failure))));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new InsightSnapshotController(service, rules, auditService(scopeService), scopeService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        String path = "/api/v1/ai/insights/v2/tabs/external";
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.observations.calls").isArray())
                .andExpect(jsonPath("$.data.observations.failureTraces").doesNotExist());

        var tracePermission = AuthPermission.builder().code("OBS_TRACE_READ").build();
        var insightPermission = AuthPermission.builder().code("OBS_INSIGHT_READ").build();
        var role = AuthRole.builder().code("TRACE_VIEWER")
                .permissions(java.util.Set.of(tracePermission, insightPermission)).build();
        var principal = CurrentUserPrincipal.from(AuthUser.builder().id(8L).username("trace-reader")
                .roles(java.util.Set.of(role)).build());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        when(scopeService.visibleSystemKeys(principal, "OBS_TRACE_READ")).thenReturn(java.util.Set.of("L2-Dispatcher"));
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.observations.failureTraces").doesNotExist());

        when(scopeService.visibleSystemKeys(principal, "OBS_TRACE_READ")).thenReturn(java.util.Set.of("L1-Manager"));
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.observations.failureTraces[0].traceIds[0]").value(traceId));
    }

    /**
     * 审计服务用内存假仓储（不引 H2）：本类只验证 **HTTP 层契约**
     * —— 路由、状态码、封套与幂等重放，与设计 §4.1 的「只读接口 + 唯一写审计」边界一致。
     */
    private static InsightAuditService auditService(SystemScopeService scopeService) {
        InsightFindingAuditRepository repository = mock(InsightFindingAuditRepository.class);
        when(repository.findByEventId(anyString())).thenReturn(Optional.empty());
        when(repository.findByFindingIdOrderByOccurredAtAsc(anyString())).thenReturn(List.of());
        when(repository.findTop50ByOrderByOccurredAtDesc()).thenReturn(List.of());
        when(repository.save(any(InsightFindingAudit.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        InsightSnapshotCache snapshotCache = mock(InsightSnapshotCache.class);
        when(snapshotCache.find(anyString())).thenReturn(Optional.empty());
        return new InsightAuditService(repository, scopeService, snapshotCache, new ObjectMapper());
    }

    @Test
    void overviewReturnsEnvelopeButNeverPretendsCoverageIsCompleteWhenItemsAreWaiting() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/overview").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.snapshotId").isNotEmpty())
                .andExpect(jsonPath("$.data.catalogVersion").value(catalog.catalogVersion()))
                .andExpect(jsonPath("$.data.sourceSha256").value(catalog.sourceSha256()))
                .andExpect(jsonPath("$.data.ruleVersion").value(rules.version()))
                .andExpect(jsonPath("$.data.window.range").value("6h"))
                .andExpect(jsonPath("$.data.window.step").value("5m"))
                // 覆盖数恒等于发布目录项数；分母不剔除等待项
                .andExpect(jsonPath("$.data.coverage.length()").value(catalog.listCatalog().size()))
                .andExpect(jsonPath("$.data.dataReadiness.coverageDenominator")
                        .value(catalog.listCatalog().size()))
                .andExpect(jsonPath("$.data.dataReadiness.waiting").isNumber())
                .andExpect(jsonPath("$.data.topInsights").isArray())
                .andExpect(jsonPath("$.data.tabSummaries.diagnosis").exists());
    }

    @Test
    void overviewDefaultsToTwentyFourHourWindow() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.window.range").value("24h"));
    }

    @Test
    void unsupportedRangeIsRejectedWithFourHundredAndAnExplicitMessage() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/overview").param("range", "120d"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                // 消息必须点明支持范围，否则调用方只能靠猜
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("30m")));
    }

    @Test
    void reviewWindowsSevenThirtyNinetyDaysUseHourlyAndDailySteps() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/overview").param("range", "7d"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.window.range").value("7d"))
                .andExpect(jsonPath("$.data.window.step").value("1h"))
                .andExpect(jsonPath("$.data.window.mode").value("review"));

        mockMvc.perform(get("/api/v1/ai/insights/v2/overview").param("range", "30d"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.window.range").value("30d"))
                .andExpect(jsonPath("$.data.window.step").value("1d"))
                .andExpect(jsonPath("$.data.window.mode").value("review"));

        mockMvc.perform(get("/api/v1/ai/insights/v2/overview").param("range", "90d"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.window.range").value("90d"))
                .andExpect(jsonPath("$.data.window.step").value("1d"))
                .andExpect(jsonPath("$.data.window.mode").value("review"));
    }

    @Test
    void unknownTabKeyIsRejectedInsteadOfSilentlyFallingBack() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/tabs/not-a-tab").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void diagnosisTabIsTheWholeCatalogPatrolWhileOtherTabsAreScoped() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/tabs/diagnosis").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tabKey").value("diagnosis"))
                .andExpect(jsonPath("$.data.metrics.length()").value(catalog.listCatalog().size()));

        mockMvc.perform(get("/api/v1/ai/insights/v2/tabs/token").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metrics.length()")
                        .value(rules.forTab(InsightTabKey.TOKEN_COST).size()));
    }

    @Test
    void refreshOnlyRecomputesTheSnapshotAndMarksItRefreshed() throws Exception {
        mockMvc.perform(post("/api/v1/ai/insights/v2/refresh").param("range", "1h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.refreshed").value(true))
                .andExpect(jsonPath("$.data.window.range").value("1h"));
    }

    @Test
    void rulesEndpointSelfDescribesVersionWindowsAndTabKeys() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.ruleVersion").value(rules.version()))
                .andExpect(jsonPath("$.data.supportedRanges.length()").value(7))
                .andExpect(jsonPath("$.data.tabKeys.length()").value(InsightTabKey.values().length))
                .andExpect(jsonPath("$.data.rules.length()").value(rules.size()));
    }

    /**
     * P2-1：两个新分区必须真的出现在**浏览器拿到的封套**里。
     * 服务层用例证明不了这一点 —— 少 put 一个键不会报错，只会让页面永远空白。
     */
    @Test
    void overviewCarriesTheReferencePartitionAndTheDataBacklog() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/overview").param("range", "24h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.historicalReferences").isArray())
                .andExpect(jsonPath("$.data.dataBacklog.total").value(catalog.listCatalog().size()))
                .andExpect(jsonPath("$.data.dataBacklog.buckets.length()").value(6))
                .andExpect(jsonPath("$.data.dataBacklog.buckets[0].bucket").value("waiting"))
                .andExpect(jsonPath("$.data.dataBacklog.buckets[0].nextStep").isNotEmpty())
                .andExpect(jsonPath("$.data.dataBacklog.note").isNotEmpty())
                // 「本 Tab 当前有没有可判定结论」必须可判：只报 candidateCount 会导致
                // 「判不了」被读成「这个 Tab 没接指标」（I-29）
                .andExpect(jsonPath("$.data.tabSummaries.diagnosis.referenceCount").isNumber())
                .andExpect(jsonPath("$.data.tabSummaries.diagnosis.candidateCount").isNumber());
    }

    @Test
    void tabSliceCarriesBothPartitionsSoTabsNeedNoSecondContract() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/tabs/diagnosis").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.historicalReferences").isArray())
                .andExpect(jsonPath("$.data.dataBacklog.buckets.length()").value(6));

        mockMvc.perform(get("/api/v1/ai/insights/v2/tabs/token").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.historicalReferences").isArray())
                .andExpect(jsonPath("$.data.dataBacklog.total").value(catalog.listCatalog().size()));
    }

    /* ==================== P3：人工处置留痕的 HTTP 契约 ==================== */

    /** 规则表自述要带出复核窗口数，页面才能把「凭什么是这个数」讲清楚。 */
    @Test
    void ruleDescriptionExposesTheReviewWindowPolicyPerRule() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rules[0].reviewWindows").value(InsightRule.DEFAULT_REVIEW_WINDOWS));
    }

    @Test
    void aValidAuditSubmissionIsAcceptedAndEchoesTheFindingContext() throws Exception {
        // ★ 命中时刻必须取**相对现在**的过去值：写成某个固定日期时，只要运行时的真实
        //   系统时间还没到那一天，就会被服务端的「detectedAt 超前」防护判 400 ——
        //   首版正是写死 `2026-09-18T00:00:00Z` 而红。（这类"用例自伤"与 I-46 同族）
        String detectedAt = Instant.now().minusSeconds(600).toString();
        mockMvc.perform(post("/api/v1/ai/insights/v2/audit")
                        .contentType("application/json")
                        .content("{\"eventId\":\"evt-http-1\",\"findingId\":\"AIINS-RUN-001-P95\","
                                + "\"findingKind\":\"current\",\"metricId\":\"RUN-001\","
                                + "\"ruleId\":\"RULE-RUN-001-P95\",\"snapshotId\":\"snap-1\","
                                + "\"detectedAt\":\"" + detectedAt + "\",\"action\":\"confirmed\","
                                + "\"actor\":\"ops\",\"note\":\"已确认\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.recorded").value(true))
                .andExpect(jsonPath("$.data.event.action").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.event.findingKind").value("CURRENT"))
                .andExpect(jsonPath("$.data.event.metricId").value("RUN-001"))
                .andExpect(jsonPath("$.data.event.detectedAt").value(detectedAt))
                .andExpect(jsonPath("$.data.event.occurredAt").isNotEmpty());
    }

    @Test
    void anInvalidAuditActionIsRejectedWithBadRequestInsteadOfSilentlyStored() throws Exception {
        mockMvc.perform(post("/api/v1/ai/insights/v2/audit")
                        .contentType("application/json")
                        .content("{\"findingId\":\"AIINS-RUN-001-P95\",\"action\":\"EXECUTE_FIX\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void anEmptyAuditTimelineSaysHasAnyFalseRatherThanZeroHandlingTime() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/audit")
                        .param("findingId", "AIINS-RUN-001-P95"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasAny").value(false))
                .andExpect(jsonPath("$.data.handled").value(false))
                .andExpect(jsonPath("$.data.eventCount").value(0))
                // `handlingSeconds` 的 null 语义（「不知道起点」≠「零耗时」）由
                // InsightAuditServiceTest 逐字钉住；这里只验证封套与路由。
                .andExpect(jsonPath("$.data.handlingNote").value("尚无人工处置动作，不计处理时长"))
                .andExpect(jsonPath("$.data.events").isEmpty());
    }

    @Test
    void theRecentAuditViewIsReadableEvenWhenNothingHasBeenRecordedYet() throws Exception {
        mockMvc.perform(get("/api/v1/ai/insights/v2/audit/recent"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasAny").value(false))
                .andExpect(jsonPath("$.data.events").isEmpty());
    }
}
