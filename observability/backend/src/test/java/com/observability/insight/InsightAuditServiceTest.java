package com.observability.insight;

import com.observability.model.InsightFindingAudit;
import com.observability.repository.InsightFindingAuditRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 人工处置审计用例（设计 39 §6 第 4 步，P3）。
 *
 * 这里断言的是三条**不变量**，不是某几个具体时刻 —— 服务刻意不注入 `Clock`
 * （见 `InsightAuditService` 类注释：为可注入时间而加第二个构造器，正是 I-26
 * 「单测绿但容器起不来」的翻版）。因此用例只钉「怎么做都不会被破坏」的性质。
 */
class InsightAuditServiceTest {

    private InsightFindingAuditRepository repository;
    private InsightAuditService service;

    @BeforeEach
    void setUp() {
        repository = mock(InsightFindingAuditRepository.class);
        when(repository.save(any(InsightFindingAudit.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.findByEventId(anyString())).thenReturn(Optional.empty());
        service = new InsightAuditService(repository);
    }

    private static InsightAuditRequest request(String action, Instant detectedAt) {
        return new InsightAuditRequest("evt-1", "AIINS-RUN-001-P95", "CURRENT", "RUN-001",
                "RULE-RUN-001-P95", "snap-1-24h-1", detectedAt, action, "ops-zhang", "已确认");
    }

    @Test
    void aConfirmedActionIsAppendedWithItsDetectionContextIntact() {
        Instant detectedAt = Instant.now().minusSeconds(600);
        Map<String, Object> result = service.record(request("confirmed", detectedAt));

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
    }

    @Test
    void replayingTheSameEventIdMustNotWriteASecondRow() {
        InsightFindingAudit existing = InsightFindingAudit.builder()
                .eventId("evt-1").findingId("AIINS-RUN-001-P95").findingKind("CURRENT")
                .metricId("RUN-001").action("CONFIRMED").occurredAt(Instant.now())
                .build();
        when(repository.findByEventId("evt-1")).thenReturn(Optional.of(existing));

        Map<String, Object> result = service.record(request("CONFIRMED", null));

        assertThat(result.get("recorded")).isEqualTo(false);
        assertThat(String.valueOf(result.get("reason"))).contains("幂等");
        verify(repository, never()).save(any(InsightFindingAudit.class));
    }

    @Test
    void unknownActionsAndMissingFindingIdAreRejectedInsteadOfBeingStored() {
        assertThatThrownBy(() -> service.record(request("DELETE_EVERYTHING", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("action 必须是");
        assertThatThrownBy(() -> service.record(new InsightAuditRequest(
                "evt-2", "  ", "CURRENT", "RUN-001", null, null, null, "CONFIRMED", null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("findingId");
        verify(repository, never()).save(any(InsightFindingAudit.class));
    }

    /** 客户端时钟明显超前时，宁可不记也不写出一条「处理时长为负」的留痕。 */
    @Test
    void aDetectionTimeFarInTheFutureIsRefusedRatherThanProducingNegativeHandlingTime() {
        assertThatThrownBy(() -> service.record(request("CONFIRMED", Instant.now().plusSeconds(3600))))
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
     *
     * ★ 首版把「最早处置」写在了 +900 那条上，而 +600 才是最早的 —— **是用例数据错了**，
     *   不是实现错了（实现当时确实按「数组里第一条处置」取，被这条用例逮住后改成了 min/max）。
     *   因此本用例保留乱序输入：它同时钉住「取极值」与「不依赖调用方排序」两件事。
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

        Map<String, Object> timeline = service.timeline("AIINS-NOPE");

        assertThat(timeline.get("hasAny")).isEqualTo(false);
        assertThat(timeline.get("eventCount")).isEqualTo(0);
        assertThat(timeline.get("handlingSeconds")).isNull();
        assertThat((List<?>) timeline.get("events")).isEmpty();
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
