package com.observability.metrics;

import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import com.observability.model.BusinessEvent;
import com.observability.model.Session;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.SessionRepository;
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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FrameworkAgnosticFunnelScopeTest {

    private static final Instant NOW = Instant.parse("2026-10-03T06:13:00Z");

    @Test
    void businessEventFunnelIsolatesSystemsAndExcludesLegacyNullSystemFromDemo() {
        BusinessEventRepository repository = mock(BusinessEventRepository.class);
        BusinessEvent jiuwenEvent = new BusinessEvent(
                1L, "sess-jw-1", "trace-jw-1", "u-jw-1", "TransferAgent",
                "mbank_page_view", null, null, "app", NOW.minusSeconds(20));
        jiuwenEvent.setSystemKey("mobile-bank-jiuwen-java");
        BusinessEvent demoLegacyEvent = new BusinessEvent(
                2L, "sess-demo-1", "trace-demo-1", "u-demo-1", "L0",
                "mbank_page_view", null, null, "app", NOW.minusSeconds(15));
        BusinessEvent langchainEvent = new BusinessEvent(
                3L, "sess-lc-1", "trace-lc-1", "u-lc-1", "PortfolioAgent",
                "mbank_page_view", null, null, "app", NOW.minusSeconds(10));
        langchainEvent.setSystemKey("langchain-assistant");

        when(repository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(any(), any()))
                .thenReturn(List.of(jiuwenEvent, demoLegacyEvent, langchainEvent));

        BusinessEventFunnelQueryAdapter adapter = new BusinessEventFunnelQueryAdapter(
                repository,
                new BackendMetricCatalog(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMinutes(10));

        MetricQuery jiuwenQuery = new MetricQuery(
                "USG-001", "ai.agent.access.user.count",
                NOW.minus(Duration.ofHours(1)), NOW, "5m", Map.of(),
                "mobile-bank-jiuwen-java", List.of("mobile-bank-jiuwen-java", "mbank-demo"));
        MetricQueryResult jiuwenResult = adapter.query(jiuwenQuery);
        assertThat(jiuwenResult.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(jiuwenResult.points().get(jiuwenResult.points().size() - 1).value()).isEqualTo(1.0);

        MetricQuery emptyGrantQuery = new MetricQuery(
                "USG-001", "ai.agent.access.user.count",
                NOW.minus(Duration.ofHours(1)), NOW, "5m", Map.of(),
                null, List.of());
        assertThat(adapter.query(emptyGrantQuery).status()).isEqualTo(MetricDataStatus.NO_DATA);

        MetricQuery multiSystemQuery = new MetricQuery(
                "USG-001", "ai.agent.access.user.count",
                NOW.minus(Duration.ofHours(1)), NOW, "5m", Map.of(),
                null, List.of("mobile-bank-jiuwen-java", "mbank-demo"));
        MetricQueryResult multiResult = adapter.query(multiSystemQuery);
        assertThat(multiResult.points()).anySatisfy(p ->
                assertThat(p.tags()).containsEntry("system_key", "mobile-bank-jiuwen-java"));
        assertThat(multiResult.points()).noneSatisfy(p ->
                assertThat(p.tags()).containsEntry("system_key", "mbank-demo"));
    }

    @Test
    void satisfactionFunnelScopesAnswerFeedbackBySessionSystemKey() {
        SessionRepository sessionRepo = mock(SessionRepository.class);
        SessionTurnRepository turnRepo = mock(SessionTurnRepository.class);
        AnswerFeedbackRepository feedbackRepo = mock(AnswerFeedbackRepository.class);
        AnswerPresentedRepository presentedRepo = mock(AnswerPresentedRepository.class);

        AnswerPresented apJiuwen = AnswerPresented.builder()
                .id(1L).eventId("ev-1").sessionId("s-jw").turnId("t-1").answerId("a-1")
                .userIdHash("uh-1").answerStatus("COMPLETED").presentedAt(NOW.minusSeconds(30)).build();
        AnswerPresented apDemo = AnswerPresented.builder()
                .id(2L).eventId("ev-2").sessionId("s-demo").turnId("t-2").answerId("a-2")
                .userIdHash("uh-2").answerStatus("COMPLETED").presentedAt(NOW.minusSeconds(25)).build();
        AnswerFeedback fbJiuwen = AnswerFeedback.builder()
                .id(1L).sessionId("s-jw").answerId("a-1").userIdHash("uh-1")
                .rating("satisfied").createdAt(NOW.minusSeconds(20)).updatedAt(NOW.minusSeconds(20)).build();
        AnswerFeedback fbDemo = AnswerFeedback.builder()
                .id(2L).sessionId("s-demo").answerId("a-2").userIdHash("uh-2")
                .rating("unsatisfied").createdAt(NOW.minusSeconds(15)).updatedAt(NOW.minusSeconds(15)).build();

        when(presentedRepo.findAllByPresentedAtBetween(any(), any())).thenReturn(List.of(apJiuwen, apDemo));
        when(feedbackRepo.findAllByCreatedAtBetween(any(), any())).thenReturn(List.of(fbJiuwen, fbDemo));
        when(sessionRepo.findBySessionIdIn(anyList())).thenReturn(List.of(
                Session.builder().systemKey("mobile-bank-jiuwen-java").producer("jiuwen").sessionId("s-jw").build(),
                Session.builder().systemKey("mbank-demo").producer("demo").sessionId("s-demo").build()));

        SatisfactionFunnelQueryAdapter adapter = new SatisfactionFunnelQueryAdapter(
                sessionRepo, turnRepo, feedbackRepo, presentedRepo,
                new BackendMetricCatalog(), Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(10));

        MetricQuery jiuwenQuery = new MetricQuery(
                "QLT-021", "ai.agent.feedback.thumb.up.rate",
                NOW.minus(Duration.ofHours(1)), NOW, "5m", Map.of(),
                "mobile-bank-jiuwen-java", List.of("mobile-bank-jiuwen-java", "mbank-demo"));
        MetricQueryResult res = adapter.query(jiuwenQuery);
        assertThat(res.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(res.points().get(res.points().size() - 1).value()).isEqualTo(1.0);
    }

    @Test
    void answerFeedbackRequiresAnUnambiguousSessionOwnerForEveryScopedMetric() {
        String spring = "mbank-demo";
        String jiuwen = "mobile-bank-jiuwen-java";
        String sharedSession = "shared-session";
        var sessionRepo = mock(SessionRepository.class);
        var answerRepo = mock(AnswerPresentedRepository.class);
        var feedbackRepo = mock(AnswerFeedbackRepository.class);
        var shown = AnswerPresented.builder().sessionId(sharedSession).answerId("a-1")
                .userIdHash("uh-1").answerStatus("COMPLETED").presentedAt(NOW.minusSeconds(30)).build();
        var rating = AnswerFeedback.builder().sessionId(sharedSession).answerId("a-1")
                .userIdHash("uh-1").rating("satisfied").createdAt(NOW.minusSeconds(20)).build();
        var springOwner = Session.builder().sessionId(sharedSession).systemKey(spring).producer("spring").build();
        var jiuwenOwner = Session.builder().sessionId(sharedSession).systemKey(jiuwen).producer("jiuwen").build();
        var otherSpringOwner = Session.builder().sessionId(sharedSession).systemKey(spring).producer("other").build();
        when(answerRepo.findAllByPresentedAtBetween(any(), any())).thenReturn(List.of(shown));
        when(feedbackRepo.findAllByCreatedAtBetween(any(), any())).thenReturn(List.of(rating));

        var adapter = new SatisfactionFunnelQueryAdapter(sessionRepo, mock(SessionTurnRepository.class),
                feedbackRepo, answerRepo, new BackendMetricCatalog(), Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofMinutes(10));
        for (String metricId : List.of("QLT-021", "QLT-022", "QLT-023", "QLT-031")) {
            var query = new MetricQuery(metricId, metricId, NOW.minusSeconds(300), NOW, "5m", Map.of(),
                    null, List.of(spring, jiuwen));

            when(sessionRepo.findBySessionIdIn(List.of(sharedSession))).thenReturn(List.of());
            assertThat(adapter.query(query.withSystemKey(spring)).points()).as("unknown owner %s", metricId).isEmpty();

            when(sessionRepo.findBySessionIdIn(List.of(sharedSession))).thenReturn(List.of(springOwner, jiuwenOwner));
            assertThat(adapter.query(query).points()).as("all-system %s", metricId).isEmpty();
            assertThat(adapter.query(query.withSystemKey(spring)).points()).as("Spring %s", metricId).isEmpty();
            assertThat(adapter.query(query.withSystemKey(jiuwen)).points()).as("Jiuwen %s", metricId).isEmpty();

            when(sessionRepo.findBySessionIdIn(List.of(sharedSession)))
                    .thenReturn(List.of(springOwner, otherSpringOwner));
            assertThat(adapter.query(query.withSystemKey(spring)).points()).as("producer collision %s", metricId).isEmpty();

            when(sessionRepo.findBySessionIdIn(List.of(sharedSession))).thenReturn(List.of(jiuwenOwner));
            assertThat(adapter.query(query.withSystemKey(jiuwen)).status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(adapter.query(query.withSystemKey(spring)).points()).isEmpty();
        }
    }
}
