package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceDetailVO;
import com.observability.dto.TraceListVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

/**
 * 2026-12-10：Trace 列表/详情的身份投影（Session / User 两列）。
 *
 * <p>现场缺陷：jiuwen 的根 {@code workflow.input} 与 SDK 的 {@code L0-DomainRouter} 落在同一毫秒，
 * 落库毫秒精度后排序由入库顺序决定；旧实现只读「最早业务 span」，另一半 trace 就读不到
 * {@code session.id}/{@code user.id}，列表显示 "-"（实测 18 条 jiuwen trace 里 9 条缺失）。
 *
 * <p>本类把三种根形状钉住：
 * <ol>
 *   <li>Spring AI：真正的 SERVER 根且最早 —— 行为必须保持不变；</li>
 *   <li>jiuwen：{@code workflow.input}（kind=INTERNAL + {@code ai.span.kind=HTTP}）排在 L0 之后 ——
 *       列表与详情都必须读到；</li>
 *   <li>属性里确实没有身份 —— 不得凭空造值（列表 null，详情「未采集」）。</li>
 * </ol>
 */
class TraceQueryIdentityProjectionTest {

    private static final String SYS = "mobile-bank-jiuwen-java";

    private final TraceQueryService svc = new TraceQueryService(
            mock(SpanRepository.class), mock(SessionRepository.class), mock(SessionTurnRepository.class),
            mock(RedisMetricsService.class), new ObjectMapper());

    /** ① Spring AI 形状：SERVER 根最早、身份在根上。 */
    @Test
    void springAiServerRootKeepsIdentityInListAndDetail() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("root", null, "SERVER", "POST /api/bank/chat", t0, 1800, SYS,
                        "{\"url.path\":\"/api/bank/chat\",\"session.id\":\"s5481b3545970\","
                                + "\"user.id\":\"45e29b4661741911a877ad1ae33c2625\"}"),
                span("l0", "root", "INTERNAL", "L0-DomainRouter", t0 + 5, 1500, SYS, "{\"intent\":\"BILL_QUERY\"}"));

        TraceListVO list = listVo(spans);
        assertEquals("s5481b3545970", list.getSessionId());
        assertEquals("45e29b4661741911a877ad1ae33c2625", list.getUserId());

        TraceDetailVO detail = detail(spans);
        assertEquals("s5481b3545970", detail.getSessionId());
        assertEquals("45e29b4661741911a877ad1ae33c2625", detail.getUserId());
    }

    /** ② jiuwen 形状：身份只在 workflow.input 上，而它排在 L0 之后（同毫秒、入库顺序靠后）。 */
    @Test
    void jiuwenWorkflowInputRootIsReadEvenWhenL0SortsFirst() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("l0", "missing-turn-boundary", "INTERNAL", "L0-DomainRouter", t0, 42294, SYS,
                        "{\"agent.layer\":\"L0\",\"intent\":\"TRANSFER\"}"),
                span("root", null, "INTERNAL", "workflow.input", t0, 42294, SYS,
                        "{\"ai.span.kind\":\"HTTP\",\"url.path\":\"/api/jiuwen/workflow-bank/chat\","
                                + "\"session.id\":\"sa112cbe3e49b\","
                                + "\"user.id\":\"83433080d380d1d1a43995e55ab67e74\"}"),
                span("run", "root", "INTERNAL", "graph.run", t0 + 30128, 12155, SYS,
                        "{\"session_id\":\"sa112cbe3e49b\"}"));

        TraceListVO list = listVo(spans);
        assertNotNull(list);
        assertEquals("sa112cbe3e49b", list.getSessionId(), "列表必须与详情同口径读到 session");
        assertEquals("83433080d380d1d1a43995e55ab67e74", list.getUserId(), "列表必须读到 user");

        TraceDetailVO detail = detail(spans);
        assertEquals("sa112cbe3e49b", detail.getSessionId());
        assertEquals("83433080d380d1d1a43995e55ab67e74", detail.getUserId());
    }

    /** ② 变体：身份只在无 parent 的根上（旧实现跨 span 聚合会把这种根跳过）。 */
    @Test
    void detailReadsIdentityFromParentlessRootInsteadOfReportingNotCollected() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("l0", "missing-turn-boundary", "INTERNAL", "L0-DomainRouter", t0, 1000, SYS,
                        "{\"intent\":\"WEALTH\"}"),
                span("root", null, "INTERNAL", "workflow.input", t0, 1000, SYS,
                        "{\"ai.span.kind\":\"HTTP\",\"url.path\":\"/api/jiuwen/workflow-bank/chat\","
                                + "\"session_id\":\"sa112cbe3e49b\","
                                + "\"user_id\":\"83433080d380d1d1a43995e55ab67e74\"}"));

        TraceDetailVO detail = detail(spans);
        assertEquals("sa112cbe3e49b", detail.getSessionId());
        assertEquals("83433080d380d1d1a43995e55ab67e74", detail.getUserId());
    }

    /** ③ 属性里没有身份：不得造值。 */
    @Test
    void absentIdentityIsNotInvented() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("l0", null, "INTERNAL", "L0-DomainRouter", t0, 500, SYS, "{\"intent\":\"CHAT\"}"));

        TraceListVO list = listVo(spans);
        assertNull(list.getSessionId());
        assertNull(list.getUserId());

        TraceDetailVO detail = detail(spans);
        assertEquals("未采集", detail.getSessionId());
        assertEquals("未采集", detail.getUserId());
    }

    /** ④ 跨系统 trace：另一段分支的身份不得投影到本行。 */
    @Test
    void otherSystemBranchIdentityDoesNotLeakIntoThisRow() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("l0", null, "INTERNAL", "L0-DomainRouter", t0, 500, SYS, "{\"intent\":\"CHAT\"}"),
                span("other-root", null, "SERVER", "POST /other/chat", t0 + 1, 400, "other-system",
                        "{\"session.id\":\"should-not-leak\",\"user.id\":\"should-not-leak\"}"));

        TraceListVO list = listVo(spans);
        assertNull(list.getSessionId());
        assertNull(list.getUserId());
    }

    @SuppressWarnings("unchecked")
    private TraceListVO listVo(List<SpanEntity> spans) throws Exception {
        Method m = TraceQueryService.class.getDeclaredMethod("buildTraceListVOFromSpans", List.class);
        m.setAccessible(true);
        return (TraceListVO) m.invoke(svc, spans);
    }

    private TraceDetailVO detail(List<SpanEntity> spans) throws Exception {
        Method m = TraceQueryService.class.getDeclaredMethod("assembleTraceDetail", String.class, List.class);
        m.setAccessible(true);
        return (TraceDetailVO) m.invoke(svc, spans.get(0).getTraceId(), spans);
    }

    private static SpanEntity span(String id, String parent, String kind, String op, long startMs,
                                   long durMs, String systemKey, String attributesJson) {
        SpanEntity e = new SpanEntity();
        e.setTraceId("t-identity");
        e.setSpanId(id);
        e.setParentSpanId(parent);
        e.setKind(kind);
        e.setOperationName(op);
        e.setSystemKey(systemKey);
        e.setServiceName(systemKey);
        e.setStartTime(Instant.ofEpochMilli(startMs));
        e.setEndTime(Instant.ofEpochMilli(startMs + durMs));
        e.setDurationMs(durMs);
        e.setStatusCode("OK");
        e.setAttributes(attributesJson);
        return e;
    }
}
