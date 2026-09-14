package com.observability.metrics;

import com.observability.model.BusinessEvent;
import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.SessionTurnRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BusinessEventFunnelQueryAdapterTest {

    private static final Instant NOW = Instant.parse("2026-09-14T04:05:00Z");

    @Test
    void reusesOneFortyDayEventSnapshotForConcurrentMetricQueriesInTheSameBucket() {
        BusinessEventRepository repository = mock(BusinessEventRepository.class);
        BusinessEvent event = new BusinessEvent(
                1L, "session-1", "trace-1", "user-1", "L0",
                "mbank_page_view", null, null, "app", NOW.minusSeconds(20));
        when(repository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(any(), any()))
                .thenReturn(List.of(event));
        BusinessEventFunnelQueryAdapter adapter = new BusinessEventFunnelQueryAdapter(
                repository,
                new BackendMetricCatalog(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMinutes(10));

        MetricQuery first = query("USG-001");
        MetricQuery second = query("USG-008");

        assertThat(adapter.query(first).points()).isNotEmpty();
        assertThat(adapter.query(second).points()).isNotEmpty();

        verify(repository, times(1))
                .findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(any(), any());
    }

    @Test
    void doesNotReuseEventSnapshotForDifferentUnalignedRanges() {
        BusinessEventRepository repository = mock(BusinessEventRepository.class);
        when(repository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(any(), any()))
                .thenReturn(List.of());
        BusinessEventFunnelQueryAdapter adapter = new BusinessEventFunnelQueryAdapter(
                repository,
                new BackendMetricCatalog(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMinutes(10));

        Instant from = NOW.minus(Duration.ofHours(1));
        adapter.query(new MetricQuery("USG-001", "ai.agent.access.user.count",
                from, NOW, "5m", Map.of()));
        adapter.query(new MetricQuery("USG-001", "ai.agent.access.user.count",
                from.plusSeconds(30), NOW.plusSeconds(30), "5m", Map.of()));

        verify(repository, times(2))
                .findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(any(), any());
    }

    @Test
    void reusesOneAnswerAndFeedbackSnapshotForTheFeedbackMetricFamily() {
        AnswerPresentedRepository answers = mock(AnswerPresentedRepository.class);
        AnswerFeedbackRepository feedback = mock(AnswerFeedbackRepository.class);
        AnswerPresented answer = AnswerPresented.builder()
                .id(1L)
                .eventId("presented-1")
                .sessionId("session-1")
                .turnId("turn-1")
                .answerId("answer-1")
                .userIdHash("user-hash-1")
                .answerStatus("COMPLETED")
                .presentedAt(NOW.minusSeconds(20))
                .build();
        AnswerFeedback rating = AnswerFeedback.builder()
                .id(1L)
                .sessionId("session-1")
                .answerId("answer-1")
                .userIdHash("user-hash-1")
                .rating("satisfied")
                .createdAt(NOW.minusSeconds(10))
                .updatedAt(NOW.minusSeconds(10))
                .build();
        when(answers.findAllByPresentedAtBetween(any(), any())).thenReturn(List.of(answer));
        when(feedback.findAllByCreatedAtBetween(any(), any())).thenReturn(List.of(rating));
        SatisfactionFunnelQueryAdapter adapter = new SatisfactionFunnelQueryAdapter(
                mock(com.observability.repository.SessionRepository.class),
                mock(SessionTurnRepository.class),
                feedback,
                answers,
                new BackendMetricCatalog(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMinutes(10));

        assertThat(adapter.query(new MetricQuery(
                "QLT-021", "ai.agent.feedback.thumb.up.count",
                NOW.minus(Duration.ofHours(1)), NOW, "5m", Map.of())).points()).isNotEmpty();
        assertThat(adapter.query(new MetricQuery(
                "QLT-022", "ai.agent.feedback.thumb.down.count",
                NOW.minus(Duration.ofHours(1)), NOW, "5m", Map.of())).points()).isNotEmpty();

        verify(answers, times(1)).findAllByPresentedAtBetween(any(), any());
        verify(feedback, times(1)).findAllByCreatedAtBetween(any(), any());
    }

    private static MetricQuery query(String metricId) {
        String canonical = metricId.equals("USG-001")
                ? "ai.agent.access.user.count"
                : "ai.agent.access.new.user.count";
        return new MetricQuery(
                metricId,
                canonical,
                NOW.minus(Duration.ofHours(1)),
                NOW,
                "5m",
                Map.of());
    }
}
