package com.observability.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceListVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Trace 列表按服务端解析的系统授权集合读数，请求参数只能收窄、不能放宽
 * （设计 §N.2.2，裁决 R-41 / 不变式 I-14），与日志纵切面
 * {@code LogQueryServiceSystemScopeTest} 同一套判据。
 *
 * <p>用真实 {@link SpanRepository}（H2）而不是 mock：{@code system_key IN (:systemKeys)} 是 SQL
 * 侧谓词，mock 只能证明「参数被传了」，证明不了「库里另一系统的行真的没出来」，也暴露不了
 * 快路径漏掉谓词的情况。
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class TraceQueryServiceSystemScopeTest {

    /** 本夹具自己声明的两个系统与「一条 trace 一个系统」的数据，不依赖服务端默认值。 */
    private static final String DEMO_SYSTEM = "mbank-demo";
    private static final String JIUWEN_SYSTEM = "openjiuwen";
    private static final String DEMO_TRACE = "a11111111111111111111111111111111";
    private static final String JIUWEN_TRACE = "b22222222222222222222222222222222";
    private static final Instant T0 = Instant.parse("2026-09-28T10:00:00Z");

    @Autowired
    private SpanRepository spanRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionTurnRepository sessionTurnRepository;

    private TraceQueryService service;

    @BeforeEach
    void seedOneBusinessTracePerSystem() {
        service = new TraceQueryService(spanRepository, sessionRepository, sessionTurnRepository,
                mock(RedisMetricsService.class), new ObjectMapper());
        spanRepository.deleteAll();
        spanRepository.saveAndFlush(businessSpan(DEMO_TRACE, DEMO_SYSTEM, "L0-DomainRouter"));
        spanRepository.saveAndFlush(businessSpan(JIUWEN_TRACE, JIUWEN_SYSTEM, "L0-DomainRouter"));
    }

    /**
     * 判据「授权集合为真子集时，另一系统的 trace 不得出现在列表里」。
     * 这条同时构造的是<strong>不带任何筛选条件</strong>的默认进页请求 ⇒ 走 SQL 分页快路径：
     * 快路径一旦漏掉谓词，这里就会看到越权 trace（只测「授权=全集」抓不到这种泄漏）。
     */
    @Test
    void anUnfilteredRequestNeverListsTracesOfTheUngrantedSystem() {
        Map<String, Object> page = list(new SystemQueryScope(null, Set.of(DEMO_SYSTEM)));

        assertThat(traceIds(page)).containsExactly(DEMO_TRACE);
        assertThat(page.get("totalElements")).isEqualTo(1);
        assertThat(page.get("applied_systems")).isEqualTo(List.of(DEMO_SYSTEM));
    }

    @Test
    void theFullAuthorizedRangeIsListedWhenNothingIsNarrowed() {
        Map<String, Object> page = list(new SystemQueryScope(null, Set.of(JIUWEN_SYSTEM, DEMO_SYSTEM)));

        assertThat(traceIds(page)).containsExactlyInAnyOrder(DEMO_TRACE, JIUWEN_TRACE);
        assertThat(page.get("applied_systems")).isEqualTo(List.of(DEMO_SYSTEM, JIUWEN_SYSTEM));
    }

    @Test
    void anAccountWithoutAnyGrantGetsAnEmptyPageRatherThanTheWholeTable() {
        Map<String, Object> page = list(new SystemQueryScope(null, Set.of()));

        assertThat(rows(page)).isEmpty();
        assertThat(page.get("totalElements")).isEqualTo(0);
        assertThat(page.get("totalPages")).isEqualTo(0);
        assertThat(page.get("applied_systems")).isEqualTo(List.of());
        assertThat(page).containsKey("applied_filters");
    }

    @Test
    void anExplicitSystemKeyInsideTheGrantNarrowsTheListToThatSystem() {
        Map<String, Object> page = list(new SystemQueryScope(JIUWEN_SYSTEM, Set.of(DEMO_SYSTEM, JIUWEN_SYSTEM)));

        assertThat(traceIds(page)).containsExactly(JIUWEN_TRACE);
        assertThat(page.get("applied_systems")).isEqualTo(List.of(JIUWEN_SYSTEM));
    }

    @Test
    void anExplicitSystemKeyOutsideTheGrantIsRefusedRatherThanWidened() {
        assertThatThrownBy(() -> list(new SystemQueryScope(JIUWEN_SYSTEM, Set.of(DEMO_SYSTEM))))
                .isInstanceOf(AccessDeniedException.class);
    }

    /**
     * 属性筛选走的是内存收集路径（另一条 SQL：{@code findBusinessTraceIdsSince}），
     * 必须与快路径同口径；同时钉住「今天完全没有」的 {@code applied_filters} 回执。
     */
    @Test
    void theAttributeFilterPathIsScopedAndEchoesTheFiltersActuallyApplied() {
        Map<String, Object> page = service.listTracesPaginated(null, "WEALTH", null, null, null,
                null, null, 50, 0, 10, new SystemQueryScope(null, Set.of(DEMO_SYSTEM)));

        assertThat(traceIds(page)).containsExactly(DEMO_TRACE);
        assertThat(page.get("applied_systems")).isEqualTo(List.of(DEMO_SYSTEM));
        @SuppressWarnings("unchecked")
        Map<String, Object> appliedFilters = (Map<String, Object>) page.get("applied_filters");
        assertThat(appliedFilters).containsEntry("intent", "WEALTH");
        // from 未提供 ⇒ 不把 TRACE_WINDOW_FLOOR（EPOCH）兜底当成用户筛选条件回显
        assertThat(appliedFilters).doesNotContainKey("from");
    }

    /**
     * 一条 traceId 同时落在两个系统（摄入侧的 CROSS_SYSTEM_TRACE 形态）时，按 Topic 87 B09 全有或全无
     * 归属规则：只有当所有归属系统都在当前范围内时该 trace 才可见，单系统视角下整条排除且不计入总数。
     */
    @Test
    void aCrossSystemTraceNeverSurfacesSpansOutsideTheGrant() {
        spanRepository.saveAndFlush(businessSpan(DEMO_TRACE, JIUWEN_SYSTEM, "L2:WealthInterpret"));

        Map<String, Object> singleSystemPage = list(new SystemQueryScope(null, Set.of(DEMO_SYSTEM)));
        assertThat(traceIds(singleSystemPage)).isEmpty();
        assertThat(singleSystemPage.get("totalElements")).isEqualTo(0);

        Map<String, Object> multiSystemPage = list(new SystemQueryScope(null, Set.of(DEMO_SYSTEM, JIUWEN_SYSTEM)));
        assertThat(traceIds(multiSystemPage)).containsExactlyInAnyOrder(DEMO_TRACE, JIUWEN_TRACE);
    }

    /**
     * 判据「合并列表逐行自带 system_key」（不变式 I-14）：跨系统合并出来的列表必须能说明每一行
     * 属于哪个系统，否则前端逐行深链与「applied_systems 之外没有第二真相」都无从判断。
     * HTTP 级实跑已经证明只断言 applied_systems 抓不到这个缺口（列表当时是空页，断言空转）。
     */
    @Test
    void everyTraceListRowCarriesTheSystemItBelongsTo() {
        Map<String, Object> page = list(new SystemQueryScope(null, Set.of(DEMO_SYSTEM, JIUWEN_SYSTEM)));

        assertThat(rows(page)).hasSize(2);
        assertThat(systemKeys(page)).containsExactlyInAnyOrder(DEMO_SYSTEM, JIUWEN_SYSTEM);
    }

    @Test
    void detailAttributionComesFromStoredSpansWithoutRequiringSessionProducer() {
        var access = service.findTraceDetailForRead(JIUWEN_TRACE, new SystemQueryScope(null, Set.of(JIUWEN_SYSTEM)));
        assertThat(access.isFound()).isTrue();
        var json = new ObjectMapper().valueToTree(access.detail());
        assertThat(json.path("systemKey").asText()).isEqualTo(JIUWEN_SYSTEM);
        assertThat(json.path("systemKeys").toString()).isEqualTo("[\"openjiuwen\"]");
    }

    @Test
    void multiSystemDetailReportsAllActualSystemsAndStillRequiresAllGrants() {
        spanRepository.saveAndFlush(businessSpan(DEMO_TRACE, JIUWEN_SYSTEM, "L2:WealthInterpret"));
        assertThat(service.findTraceDetailForRead(DEMO_TRACE, new SystemQueryScope(null, Set.of(DEMO_SYSTEM))).isFound()).isFalse();
        var access = service.findTraceDetailForRead(DEMO_TRACE, new SystemQueryScope(null, Set.of(DEMO_SYSTEM, JIUWEN_SYSTEM)));
        assertThat(access.isFound()).isTrue();
        var json = new ObjectMapper().valueToTree(access.detail());
        assertThat(json.path("systemKey").isNull()).isTrue();
        assertThat(json.path("systemKeys").toString()).isEqualTo("[\"mbank-demo\",\"openjiuwen\"]");
    }

    private Map<String, Object> list(SystemQueryScope scope) {
        return service.listTracesPaginated(null, null, null, null, null, null, null, 50, 0, 10, scope);
    }

    private List<TraceListVO> rows(Map<String, Object> page) {
        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        return content;
    }

    private List<String> traceIds(Map<String, Object> page) {
        return rows(page).stream().map(TraceListVO::getTraceId).toList();
    }

    private List<String> systemKeys(Map<String, Object> page) {
        return rows(page).stream().map(TraceListVO::getSystemKey).toList();
    }

    private List<String> agentChain(Map<String, Object> page) {
        return rows(page).stream().map(TraceListVO::getAgentChain).toList();
    }

    private static SpanEntity businessSpan(String traceId, String systemKey, String operationName) {
        SpanEntity span = new SpanEntity();
        span.setTraceId(traceId);
        span.setSpanId(operationName + "-" + systemKey);
        span.setSystemKey(systemKey);
        span.setServiceName(systemKey + "-service");
        span.setOperationName(operationName);
        span.setKind("INTERNAL");
        span.setStartTime(T0);
        span.setEndTime(T0.plusMillis(120));
        span.setDurationMs(120L);
        span.setStatusCode("OK");
        span.setAttributes("{\"intent\":\"WEALTH\",\"user_id\":\"u-" + systemKey + "\"}");
        return span;
    }
}
