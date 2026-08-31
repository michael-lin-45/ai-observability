package com.observability.service;

import com.observability.dto.BusinessEventAggRow;
import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BusinessEventQueryService unit tests use explicit fixtures only. Generated
 * demo totals are not acceptance evidence and are disabled in normal runtime.
 */
@ExtendWith(MockitoExtension.class)
class BusinessEventQueryServiceTest {

    @Mock
    private BusinessEventRepository repository;

    @InjectMocks
    private BusinessEventQueryService queryService;

    private BusinessEvent be(String eventType, String cardType, String source, String agent, Instant ts) {
        return new BusinessEvent(null, "sid", "tid", "uid", agent, eventType, cardType, source, "web", ts);
    }

    @Test
    void getEventCount_returnsObservedCardClickCount() {
        when(repository.countByEventTypeAndCreatedAtBetween(eq("mbank_card_click"), any(), any()))
                .thenReturn(3L);
        long count = queryService.getEventCount("mbank_card_click", null, null);
        assertEquals(3L, count);
    }

    @Test
    void getEventCount_returnsObservedHumanClickCount() {
        when(repository.countByEventTypeAndCreatedAtBetween(eq("mbank_human_click"), any(), any()))
                .thenReturn(2L);
        long count = queryService.getEventCount("mbank_human_click", null, null);
        assertEquals(2L, count);
    }

    @Test
    void getEventCount_nullWindowDefaultsToLast7Days() {
        // from/to 为 null 应回退为近 7 天窗口，方法可正常返回且不抛错
        when(repository.countByEventTypeAndCreatedAtBetween(anyString(), any(), any())).thenReturn(42L);
        long count = queryService.getEventCount("mbank_card_click", null, null);
        assertEquals(42L, count);
        verify(repository).countByEventTypeAndCreatedAtBetween(eq("mbank_card_click"), any(), any());
    }

    @Test
    void getEventCount_and_aggregate_areConsistent() {
        // 入库 / getEventCount / aggregate 一致性：
        // 同一内存数据源下，getEventCount(total) == Σ aggregate(groupBy) == 入库行数
        Instant now = Instant.now();
        List<BusinessEvent> events = List.of(
                be("mbank_card_click", "credit_card", null, "agentA", now.minusSeconds(10)),
                be("mbank_card_click", "credit_card", null, "agentA", now.minusSeconds(20)),
                be("mbank_card_click", "debit_card", null, "agentB", now.minusSeconds(30)),
                be("mbank_card_click", "credit_card", null, "agentA", now.minusSeconds(40)),
                be("mbank_card_click", "loan", null, "agentB", now.minusSeconds(50))
        );
        when(repository.findByEventType("mbank_card_click")).thenReturn(events);
        when(repository.countByEventTypeAndCreatedAtBetween(eq("mbank_card_click"), any(), any()))
                .thenReturn((long) events.size());

        long count = queryService.getEventCount("mbank_card_click", null, null);
        List<BusinessEventAggRow> byCard = queryService.aggregate("mbank_card_click", "card_type", null, null);
        List<BusinessEventAggRow> byAgent = queryService.aggregate("mbank_card_click", "agent", null, null);

        assertEquals(5L, count);
        assertEquals(5L, byCard.stream().mapToLong(BusinessEventAggRow::getCount).sum());
        assertEquals(5L, byAgent.stream().mapToLong(BusinessEventAggRow::getCount).sum());
        // card_type 维度分组数：credit_card(3) / debit_card(1) / loan(1) = 3 组
        assertEquals(3, byCard.size());

        // 时间窗过滤生效：收紧到最近 25s，仅 10s/20s 两条（共 5 条中）落入窗口
        Instant from = now.minusSeconds(25);
        List<BusinessEventAggRow> recent = queryService.aggregate("mbank_card_click", "card_type", from, now);
        assertEquals(2L, recent.stream().mapToLong(BusinessEventAggRow::getCount).sum());
    }

    @Test
    void aggregate_groupBy_source_for_human_click() {
        Instant now = Instant.now();
        List<BusinessEvent> events = List.of(
                be("mbank_human_click", null, "chat_bar", "agentA", now.minusSeconds(10)),
                be("mbank_human_click", null, "card_menu", "agentA", now.minusSeconds(20)),
                be("mbank_human_click", null, "timeout", "agentB", now.minusSeconds(30)),
                be("mbank_human_click", null, "chat_bar", "agentA", now.minusSeconds(40))
        );
        when(repository.findByEventType("mbank_human_click")).thenReturn(events);
        List<BusinessEventAggRow> rows = queryService.aggregate("mbank_human_click", "source", null, null);
        // source 维度：chat_bar(2) / card_menu(1) / timeout(1) = 3 组
        assertEquals(3, rows.size());
        long chatBar = rows.stream()
                .filter(r -> "chat_bar".equals(r.getGroupKey()))
                .mapToLong(BusinessEventAggRow::getCount).sum();
        assertEquals(2L, chatBar);
    }

    @Test
    void aggregate_nullGroupBy_fallsBackToEventType() {
        Instant now = Instant.now();
        when(repository.findByEventType("mbank_card_click"))
                .thenReturn(List.of(be("mbank_card_click", "credit_card", null, "agentA", now)));
        List<BusinessEventAggRow> rows = queryService.aggregate("mbank_card_click", null, null, null);
        assertEquals(1, rows.size());
        assertEquals("mbank_card_click", rows.get(0).getGroupKey());
    }

    @Test
    void aggregate_unknownGroupBy_fallsBackToEventType() {
        Instant now = Instant.now();
        when(repository.findByEventType("mbank_card_click"))
                .thenReturn(List.of(be("mbank_card_click", "credit_card", null, "agentA", now)));
        List<BusinessEventAggRow> rows = queryService.aggregate("mbank_card_click", "no_such_dim", null, null);
        assertEquals(1, rows.size());
        assertEquals("mbank_card_click", rows.get(0).getGroupKey());
    }

    @Test
    void getEventCount_emptyWindow_returnsZero() {
        when(repository.countByEventTypeAndCreatedAtBetween(anyString(), any(), any())).thenReturn(0L);
        assertEquals(0L, queryService.getEventCount("mbank_card_click", null, null));
    }
}
