package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceListVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

class TraceQueryServiceListFilterTest {

    private static final String FULL_ID = "b8eb598e7dfd75e9b930742331acbe42";
    private static final Instant T0 = Instant.parse("2026-09-07T11:58:53Z");

    /**
     * 夹具自己声明授权集合：本类的 span 显式写入 systemKey
     * {@code mbank-demo} 上。存量的服务端默认不是「全部系统」，所以这里必须点名授权，
     * 否则用例读不到东西。
     */
    private static final SystemQueryScope GRANTED = new SystemQueryScope(null, Set.of("mbank-demo"));

    private SpanRepository spanRepository;
    private TraceQueryService svc;

    @BeforeEach
    void setUp() {
        spanRepository = mock(SpanRepository.class);
        svc = new TraceQueryService(
                spanRepository,
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper());
    }

    @Test
    void sanitizeStripsEllipsisAndNonHex() {
        assertEquals("b8eb598e7dfd75e9b93",
                TraceQueryService.sanitizeTraceIdQuery("b8eb598e7dfd75e9b93..."));
        assertEquals("b8eb598e7dfd75e9b93",
                TraceQueryService.sanitizeTraceIdQuery("  b8eb598e7dfd75e9b93… "));
    }

    @Test
    void listByExactTraceIdSkipsBusinessWindow() {
        List<SpanEntity> spans = businessSpans(FULL_ID);
        when(spanRepository.findByTraceIdOrderByStartTimeAsc(FULL_ID)).thenReturn(spans);
        when(spanRepository.findByTraceIdIn(List.of(FULL_ID))).thenReturn(spans);

        Map<String, Object> page = svc.listTracesPaginated(
                Instant.now(), null, null, null, null, FULL_ID, null, 50, 0, 10, GRANTED);

        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        assertEquals(1, content.size());
        assertEquals(FULL_ID, content.get(0).getTraceId());
        verify(spanRepository, never()).findBusinessTraceIdsSince(any(), anyInt(), anyList());
    }

    @Test
    void listByTraceIdPrefixResolvesFullId() {
        String prefix = "b8eb598e7dfd75e9b93";
        List<SpanEntity> spans = businessSpans(FULL_ID);
        when(spanRepository.findByTraceIdOrderByStartTimeAsc(prefix)).thenReturn(List.of());
        when(spanRepository.findTraceIdsByPrefix(prefix, 50, List.of("mbank-demo")))
                .thenReturn(List.of(FULL_ID));
        when(spanRepository.findByTraceIdIn(List.of(FULL_ID))).thenReturn(spans);

        Map<String, Object> page = svc.listTracesPaginated(
                Instant.now(), null, null, null, null, prefix + "...", null, 50, 0, 10, GRANTED);

        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        assertEquals(1, content.size());
        assertEquals(FULL_ID, content.get(0).getTraceId());
        assertTrue(content.get(0).getIntent().contains("WEALTH"));
    }

    @Test
    void listNoFilterUsesSqlPagedFastPath() {
        // 0910 性能整改：无筛选进页默认态走 SQL 侧分页（窗口查询返回 [traceId, total] 行），
        // 不再全量枚举业务 trace 后内存分页
        List<SpanEntity> spans = businessSpans(FULL_ID);
        when(spanRepository.findBusinessTracePageSince(any(), anyInt(), anyInt(), anyList()))
                .thenReturn(List.<Object[]>of(new Object[]{FULL_ID, 1L}));
        when(spanRepository.findByTraceIdIn(List.of(FULL_ID))).thenReturn(spans);

        Map<String, Object> page = svc.listTracesPaginated(
                Instant.now(), null, null, null, null, null, null, 50, 0, 10, GRANTED);

        assertEquals(1, page.get("totalElements"));
        assertEquals(1, page.get("totalPages"));
        assertEquals(0, page.get("number"));
        assertEquals(10, page.get("size"));
        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        assertEquals(1, content.size());
        assertEquals(FULL_ID, content.get(0).getTraceId());
        verify(spanRepository, never()).findBusinessTraceIdsSince(any(), anyInt(), anyList());
    }

    @Test
    void listWithoutFromUsesFullStaticPaging() {
        // ★ 0915 裁决：24h 周期只对「指标」有效；trace / session 是**静态记录** ⇒
        // 列表未传 from 时必须全表静态分页（from = Instant.EPOCH），才能按固定 size 翻到表尾。
        // 若此断言失败，说明有人把 24h 窗口兜底加回来了 ⇒ 前端 totalElements 被压小、
        // "下一条"会在中途判定到底而卡住或空白（本次修复的原始 bug）。
        when(spanRepository.findBusinessTracePageSince(any(), anyInt(), anyInt(), anyList()))
                .thenReturn(List.of());

        svc.listTracesPaginated(null, null, null, null, null, null, null, 50, 0, 10, GRANTED);

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(spanRepository).findBusinessTracePageSince(fromCaptor.capture(), anyInt(), anyInt(), anyList());
        assertEquals(Instant.EPOCH, fromCaptor.getValue());
    }

    @Test
    void attributeFilterCandidateCapIsLargeEnoughForWholeTable() {
        // ★ 0915：属性筛选路径的候选池 cap 会**同时决定 totalElements**（= 筛选后命中条数）。
        // 旧口径上限 2000、且 limit=500 时刚好顶到 2000 ⇒ 表内业务 trace 超过候选池后，
        // 列表末页提前"到底"，前端"下一条"卡住/空白。这里钉住候选池下限。
        List<SpanEntity> spans = businessSpans(FULL_ID);
        when(spanRepository.findBusinessTraceIdsSince(any(), anyInt(), anyList())).thenReturn(List.of(FULL_ID));
        when(spanRepository.findByTraceIdIn(List.of(FULL_ID))).thenReturn(spans);

        svc.listTracesPaginated(Instant.EPOCH, "WEALTH", null, null, null, null, null, 10, 0, 10, GRANTED);

        ArgumentCaptor<Integer> capCaptor = ArgumentCaptor.forClass(Integer.class);
        verify(spanRepository).findBusinessTraceIdsSince(any(), capCaptor.capture(), anyList());
        assertTrue(capCaptor.getValue() >= 5000,
                "候选池上限须显著大于全表业务 trace 数，实际=" + capCaptor.getValue());
    }

    @Test
    void listWithIntentFilterKeepsFullCollectPath() {
        // 属性筛选需解析 attributes 跨 span 匹配，保留全量收集路径
        List<SpanEntity> spans = businessSpans(FULL_ID);
        when(spanRepository.findBusinessTraceIdsSince(any(), anyInt(), anyList())).thenReturn(List.of(FULL_ID));
        when(spanRepository.findByTraceIdIn(List.of(FULL_ID))).thenReturn(spans);

        Map<String, Object> page = svc.listTracesPaginated(
                Instant.now(), "WEALTH", null, null, null, null, null, 50, 0, 10, GRANTED);

        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        assertEquals(1, content.size());
        verify(spanRepository, never()).findBusinessTracePageSince(any(), anyInt(), anyInt(), anyList());
    }

    @Test
    void listByCanonicalSessionIncludesOpenJiuwenJavaWorkflowSpans() {
        String sessionId = "openjiuwen-java-session-1";
        List<SpanEntity> spans = List.of(
                span(FULL_ID, "workflow", null, "INTERNAL", "90274d044a2b437788bdab7e27c9d694", 0, 120,
                        "{\"gen_ai.system\":\"openjiuwen\",\"openjiuwen.invoke_id\":\"workflow-1\",\"session.id\":\"" + sessionId + "\"}"),
                span(FULL_ID, "tool", "workflow", "INTERNAL", "component.tool", 10, 80,
                        "{\"gen_ai.system\":\"openjiuwen\",\"openjiuwen.invoke_id\":\"tool-1\",\"gen_ai.operation.name\":\"execute_tool\",\"session.id\":\"" + sessionId + "\"}"));
        when(spanRepository.findBusinessTraceIdsSince(any(), anyInt(), anyList())).thenReturn(List.of(FULL_ID));
        when(spanRepository.findByTraceIdIn(List.of(FULL_ID))).thenReturn(spans);

        Map<String, Object> page = svc.listTracesPaginated(
                Instant.EPOCH, null, sessionId, null, null, null, null, 50, 0, 10, GRANTED);

        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        assertEquals(1, content.size());
        assertEquals(FULL_ID, content.get(0).getTraceId());
        assertEquals(sessionId, content.get(0).getSessionId());
        assertNotNull(content.get(0).getStatusCode());
        assertEquals(120L, content.get(0).getDurationMs());
    }

    @Test
    void listPageBeyondRangeReturnsEmptyContentWithTotal() {
        // 越界页：主查询返回空页 → 回查第 0 页取真实 total，content 保持为空
        when(spanRepository.findBusinessTracePageSince(any(), anyInt(), anyInt(), anyList()))
                .thenReturn(List.of(),
                        List.<Object[]>of(new Object[]{FULL_ID, 1L}));

        Map<String, Object> page = svc.listTracesPaginated(
                Instant.now(), null, null, null, null, null, null, 50, 5, 10, GRANTED);

        assertEquals(1, page.get("totalElements"));
        assertEquals(1, page.get("totalPages"));
        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        assertTrue(content.isEmpty());
        verify(spanRepository, never()).findByTraceIdIn(any());
    }

    private static List<SpanEntity> businessSpans(String traceId) {
        return List.of(
                span(traceId, "http", null, "SERVER", "HTTP POST /api/bank/chat", 0, 1200, null),
                span(traceId, "l0", "http", "INTERNAL", "L0-DomainRouter", 10, 40,
                        "{\"intent\":\"WEALTH\",\"routing.mode\":\"deterministic\"}"),
                span(traceId, "g", "http", "INTERNAL", "agent.graph.run WealthInterpretGraph", 80, 1000, null)
        );
    }

    private static SpanEntity span(String traceId, String id, String parent, String kind, String op,
                                   long startOffMs, long durMs, String attributesJson) {
        SpanEntity e = new SpanEntity();
        e.setSystemKey("mbank-demo");
        e.setTraceId(traceId);
        e.setSpanId(id);
        e.setParentSpanId(parent);
        e.setKind(kind);
        e.setOperationName(op);
        e.setStartTime(T0.plusMillis(startOffMs));
        e.setEndTime(T0.plusMillis(startOffMs + durMs));
        e.setDurationMs(durMs);
        e.setStatusCode("OK");
        e.setAttributes(attributesJson);
        return e;
    }
}
