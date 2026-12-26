package com.observability.insight;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.InsightFindingAudit;
import com.observability.repository.InsightFindingAuditRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import com.observability.security.SystemScopeView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 人工处置审计用例（设计 39 §6 第 4 步，P3；B1-R03 范围收口后适配）。
 *
 * 这里断言的是不变量，不是某几个具体时刻 —— 服务刻意不注入 `Clock`。
 * B1-R03 之后构造器带 4 个依赖（审计仓储 + 授权解析 + 快照缓存 + JSON），
 * 范围元数据全部由服务端从 mock 的授权集合计算，客户端 body 不参与。
 * 范围隔离本身（他域 404 / UNKNOWN 行 / 越权快照）由 InsightAuditScopeTest 钉住。
 */
class InsightAuditServiceTest {

    private static final String AUTHORIZATION_VERSION = "authv-7";
    private static final List<String> AUTHORIZED = List.of("L1-Manager");

    private InsightFindingAuditRepository repository;
    private SystemScopeService systemScopeService;
    private InsightAuditService service;
    private CurrentUserPrincipal principal;

    @BeforeEach
    void setUp() {
        repository = mock(InsightFindingAuditRepository.class);
        when(repository.save(any(InsightFindingAudit.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.findByEventId(anyString())).thenReturn(Optional.empty());

        systemScopeService = mock(SystemScopeService.class);
        principal = principal("OBS_ADMIN", "ops-real");
        when(systemScopeService.requireReadableSystems(isNull(), eq(PermissionCodes.OBS_INSIGHT_ACTION),
                any(CurrentUserPrincipal.class)))
                .thenReturn(AUTHORIZED);
        when(systemScopeService.snapshot(any(CurrentUserPrincipal.class)))
                .thenReturn(new SystemScopeView(AUTHORIZED, AUTHORIZATION_VERSION));

        InsightSnapshotCache snapshotCache = mock(InsightSnapshotCache.class);
        when(snapshotCache.find(anyString())).thenReturn(Optional.empty());

        service = new InsightAuditService(
                repository, systemScopeService, snapshotCache, new ObjectMapper());
    }

    private static CurrentUserPrincipal principal(String roleCode, String username) {
        return CurrentUserPrincipal.from(AuthUser.builder()
                .id(7L).username(username)
                .roles(Set.of(AuthRole.builder().code(roleCode).name(roleCode).build()))
                .build());
    }

    private static InsightAuditRequest request(String action, Instant detectedAt) {
        return new InsightAuditRequest("evt-1", "AIINS-RUN-001-P95", "CURRENT", "RUN-001",
                "RULE-RUN-001-P95", "snap-1-24h-1", detectedAt, action, "ops-zhang", "已确认");
    }

    @Test
    void aConfirmedActionIsAppendedWithItsDetectionContextIntact() {
        Instant detectedAt = Instant.now().minusSeconds(600);
        Map<String, Object> result = service.record(request("confirmed", detectedAt), principal);

        assertThat(result.get("recorded")).isEqualTo(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> event = (Map<String, Object>) result.get("event");
        // 小写 action 必须被规整，否则同一动作在库里出现两种写法
        assertThat(event.get("action")).isEqualTo("CONFIRMED");
        assertThat(event.get("metricId")).isEqualTo("RUN-001");
        assertThat(event.get("ruleId")).isEqualTo("RULE-RUN-001-P95");
        assertThat(event.get("snapshotId")).isEqualTo("snap-1-24h-1");
        assertThat(event.get("detectedAt")).isEqualTo(detectedAt.toString());
        assertThat(event.get("occurredAt")).isNotNull();
        // B1-R03：actor 取认证主体，不信任 body 里的 "ops-zhang"
        assertThat(event.get("actor")).isEqualTo("ops-real");
        // B1-R03：范围元数据全部服务端计算并随回读返回
        assertThat(event.get("scopeKind")).isEqualTo(InsightScopeContext.KIND_SYSTEM);
        assertThat(event.get("appliedSystems")).isEqualTo("[\"L1-Manager\"]");
        assertThat(event.get("authorizationVersion")).isEqualTo(AUTHORIZATION_VERSION);
        assertThat(event.get("systemKey")).isEqualTo("L1-Manager");
        assertThat(String.valueOf(event.get("scopeFingerprint"))).isNotBlank();
    }

    @Test
    void replayingTheSameEventIdMustNotWriteASecondRow() {
        InsightFindingAudit existing = visibleRow("evt-1");
        when(repository.findByEventId("evt-1")).thenReturn(Optional.of(existing));

        Map<String, Object> result = service.record(request("CONFIRMED", null), principal);

        assertThat(result.get("recorded")).isEqualTo(false);
        assertThat(String.valueOf(result.get("reason"))).contains("幂等");
        verify(repository, never()).save(any(InsightFindingAudit.class));
    }

    @Test
    void unknownActionsAndMissingFindingIdAreRejectedInsteadOfBeingStored() {
        assertThatThrownBy(() -> service.record(request("DELETE_EVERYTHING", null), principal))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("action 必须是");
        assertThatThrownBy(() -> service.record(new InsightAuditRequest(
                "evt-2", "  ", "CURRENT", "RUN-001", null, null, null, "CONFIRMED", null, null), principal))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("findingId");
        verify(repository, never()).save(any(InsightFindingAudit.class));
    }

    /** 客户端时钟明显超前时，宁可不记也不写出一条「处理时长为负」的留痕。 */
    @Test
    void aDetectionTimeFarInTheFutureIsRefusedRatherThanProducingNegativeHandlingTime() {
        assertThatThrownBy(() -> service.record(request("CONFIRMED", Instant.now().plusSeconds(3600)), principal))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("detectedAt 晚于服务端时间");
    }

    /**
     * 处理时长的两条边界，分别对应两种**很容易搞混**的语义：
     *   ① 只下钻过一次 ⇒ 不算处置，`handlingSeconds` 必须是 `null` 而不是 0；
     *   ② 有处置但没有命中时刻 ⇒ 起点未知，同样必须是 `null`（I-43 纪律）。
     */
    @Test
    void handlingSecondsStaysNullWhenNothingWasHandledOrTheDetectionTimeIsUnknown() {
        Instant detectedAt = Instant.parse("2026-09-18T02:00:00Z");

        Map<String, Object> navigatedOnly = service.timelineOf("AIINS-X", List.of(
                row("NAVIGATED", detectedAt, detectedAt.plusSeconds(30))));
        assertThat(navigatedOnly.get("handled")).isEqualTo(false);
        assertThat(navigatedOnly.get("handlingSeconds")).isNull();
        assertThat(String.valueOf(navigatedOnly.get("handlingNote"))).contains("尚无人工处置动作");

        Map<String, Object> withoutDetection = service.timelineOf("AIINS-X", List.of(
                row("CONFIRMED", null, detectedAt)));
        assertThat(withoutDetection.get("handled")).isEqualTo(true);
        assertThat(withoutDetection.get("handlingSeconds")).isNull();
        assertThat(String.valueOf(withoutDetection.get("handlingNote"))).contains("命中时刻未知");
    }

    /**
     * 三个聚合量都取极值，与数组顺序无关。
     */
    @Test
    void handlingSecondsUsesTheEarliestDetectionAndTheEarliestHandlingRegardlessOfInputOrder() {
        Instant detectedAt = Instant.parse("2026-09-18T02:00:00Z");
        List<InsightFindingAudit> rows = new ArrayList<>();
        rows.add(row("NAVIGATED", null, detectedAt.plusSeconds(120)));
        rows.add(row("REJECTED", null, detectedAt.plusSeconds(900)));        // 较晚的处置
        rows.add(row("CONFIRMED", detectedAt, detectedAt.plusSeconds(600))); // 最早命中时刻 + 最早处置

        Map<String, Object> timeline = service.timelineOf("AIINS-X", rows);

        assertThat(timeline.get("handled")).isEqualTo(true);
        assertThat(timeline.get("detectedAt")).isEqualTo(detectedAt.toString());
        // 600 = 首次人工处置（+600）− 命中时刻（+0）；用 +900 会把处理时长**报大** 5 分钟
        assertThat(timeline.get("handlingSeconds")).isEqualTo(600L);
        assertThat(timeline.get("lastActionAt")).isEqualTo(detectedAt.plusSeconds(900).toString());
        assertThat(timeline.get("eventCount")).isEqualTo(3);
    }

    @Test
    void anEmptyTimelineSaysSoInsteadOfPretendingZeroSeconds() {
        when(repository.findByFindingIdOrderByOccurredAtAsc("AIINS-NOPE")).thenReturn(List.of());

        Map<String, Object> timeline = service.timeline("AIINS-NOPE", principal);

        assertThat(timeline.get("hasAny")).isEqualTo(false);
        assertThat(timeline.get("eventCount")).isEqualTo(0);
        assertThat(timeline.get("handlingSeconds")).isNull();
        assertThat((List<?>) timeline.get("events")).isEmpty();
    }

    /** 一条对当前授权可见的既有行（带 B1-R03 范围元数据）。 */
    private static InsightFindingAudit visibleRow(String eventId) {
        return InsightFindingAudit.builder()
                .eventId(eventId).findingId("AIINS-RUN-001-P95").findingKind("CURRENT")
                .metricId("RUN-001").action("CONFIRMED").occurredAt(Instant.now())
                .actor("ops-real")
                .scopeKind(InsightScopeContext.KIND_SYSTEM)
                .appliedSystemsJson("[\"L1-Manager\"]")
                .scopeFingerprint(SystemScopeService.revisionOf(AUTHORIZED))
                .authorizationVersion(AUTHORIZATION_VERSION)
                .systemKey("L1-Manager")
                .build();
    }

    private static InsightFindingAudit row(String action, Instant detectedAt, Instant occurredAt) {
        return InsightFindingAudit.builder()
                .eventId("evt-" + action + "-" + occurredAt)
                .findingId("AIINS-X")
                .findingKind("CURRENT")
                .metricId("RUN-001")
                .action(action)
                .detectedAt(detectedAt)
                .occurredAt(occurredAt)
                .build();
    }
}
