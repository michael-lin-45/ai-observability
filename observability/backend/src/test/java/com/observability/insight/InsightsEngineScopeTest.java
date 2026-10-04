package com.observability.insight;

import com.observability.model.Session;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.AIInsightsService;
import com.observability.service.InsightsEngineService;
import com.observability.service.MetricsQueryService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * B1-R03 引擎报告范围合同（用例 210/211 引擎侧）：
 * 报告缓存按范围段隔离、refresh 只清当前范围、他域会话根因与「不存在」同形。
 */
@ExtendWith(MockitoExtension.class)
class InsightsEngineScopeTest {

    private static final InsightScopeContext SCOPE_A =
            InsightScopeContext.of(List.of("L0-DomainRouter"), "authv-1");
    private static final InsightScopeContext SCOPE_B =
            InsightScopeContext.of(List.of("L1-Manager"), "authv-1");

    @Mock private MetricsAggRepository metricsAggRepository;
    @Mock private SpanRepository spanRepository;
    @Mock private SessionRepository sessionRepository;
    @Mock private SessionTurnRepository sessionTurnRepository;
    @Mock private AIInsightsService aiInsightsService;
    @Mock private RedisMetricsService redisMetricsService;
    @Mock private MetricsQueryService metricsQueryService;

    private InsightsEngineService engine;

    @BeforeEach
    void setUp() throws Exception {
        engine = new InsightsEngineService(metricsAggRepository, spanRepository,
                sessionRepository, sessionTurnRepository, aiInsightsService, redisMetricsService,
                metricsQueryService);
        // 纯 new 构造时 readOnly 为 Java 默认 false；生产由 @Value("${insights.readonly:true}") 注入
        java.lang.reflect.Field readOnly = InsightsEngineService.class.getDeclaredField("readOnly");
        readOnly.setAccessible(true);
        readOnly.set(engine, true);
        lenient().when(sessionRepository.findScopedByTimeRange(any(), any(), any()))
                .thenReturn(List.<Session>of());
        lenient().when(sessionRepository.countBySystemKeyInAndStartTimeBetween(any(), any(), any()))
                .thenReturn(0L);
        lenient().when(sessionRepository.findScopedBySatisfactionRating(
                anyString(), any(), any(), any(), any(PageRequest.class))).thenReturn(Page.empty());
        lenient().when(sessionRepository.findByStatusAndSystemKeyInAndStartTimeBetween(
                anyString(), any(), any(), any(), any(PageRequest.class))).thenReturn(Page.empty());
        lenient().when(sessionTurnRepository.findBySessionIdAndSystemKeyInOrderByTurnNumberAsc(
                anyString(), any())).thenReturn(List.of());
        lenient().when(spanRepository.findByTraceIdInAndSystemKeyIn(any(), any()))
                .thenReturn(List.of());
    }

    @Test
    void reportCacheIsIsolatedPerScopeSegment() throws Exception {
        Map<String, Object> reportA = engine.generateReport(SCOPE_A);
        Thread.sleep(20); // 让 generatedAt 可区分（缓存命中与否的判据）
        Map<String, Object> reportB = engine.generateReport(SCOPE_B);

        // 信封必须自带范围元数据：调用方可核对我看到的确实是自己的范围
        assertThat(reportA.get("appliedSystems")).isEqualTo(SCOPE_A.appliedSystems());
        assertThat(reportA.get("scopeFingerprint")).isEqualTo(SCOPE_A.scopeFingerprint());
        assertThat(reportB.get("appliedSystems")).isEqualTo(SCOPE_B.appliedSystems());
        assertThat(reportB.get("scopeFingerprint")).isEqualTo(SCOPE_B.scopeFingerprint());
        // B 不是 A 的缓存回放：两份报告的 generatedAt 必须不同（各自真实计算）
        assertThat(reportB.get("generatedAt")).isNotEqualTo(reportA.get("generatedAt"));
    }

    @Test
    void refreshingScopeAKeepsScopeBsCachedReportIntact() throws Exception {
        Map<String, Object> reportB1 = engine.generateReport(SCOPE_B);
        engine.generateReport(SCOPE_A);
        Thread.sleep(20);

        // A refresh：只清 A 的缓存段
        engine.refresh(SCOPE_A);

        // B 再取：命中自己的缓存段，generatedAt 不变（未被 A 的 refresh 波及）
        Map<String, Object> reportB2 = engine.generateReport(SCOPE_B);
        assertThat(reportB2.get("generatedAt"))
                .as("refresh(A) 不得清掉 B 的报告缓存")
                .isEqualTo(reportB1.get("generatedAt"));
    }

    @Test
    void anOutOfScopeSessionRootCauseIsShapedLikeANonexistentOne() {
        // 他域/不存在 session：轮次与 span 都查不到 ⇒ 同形兜底卡，不泄露存在性差异
        Map<String, Object> otherDomain = engine.analyzeSlowSession("session-of-L2", SCOPE_A);
        Map<String, Object> nonexistent = engine.analyzeSlowSession("no-such-session", SCOPE_A);

        List<?> candidatesOther = (List<?>) otherDomain.get("rootCauseCandidates");
        List<?> candidatesMissing = (List<?>) nonexistent.get("rootCauseCandidates");
        assertThat(candidatesOther).hasSize(1);
        assertThat(candidatesMissing).hasSize(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> otherCard = (Map<String, Object>) candidatesOther.get(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> missingCard = (Map<String, Object>) candidatesMissing.get(0);
        assertThat(otherCard.get("spanName")).isEqualTo("<unknown>");
        assertThat(otherCard).isEqualTo(missingCard);
    }
}
