package com.observability.metrics;

import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import com.observability.model.Session;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.service.SatisfactionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@Import(SatisfactionService.class)
class AnswerFeedbackHistoryPersistenceTest {
    private static final String SYSTEM = "mbank-demo";
    private static final String OWNER = "a".repeat(64);
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Autowired private AnswerFeedbackRepository feedback;
    @Autowired private AnswerPresentedRepository answers;
    @Autowired private SessionRepository sessions;
    @Autowired private SessionTurnRepository turns;
    @Autowired private SatisfactionService writes;

    @Test
    void changingAStoredVoteAfterClosePreservesTheOriginalWindow() {
        Instant closed = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(15);
        Instant from = closed.minusSeconds(300);
        Instant votedAt = closed.minusSeconds(3);
        sessions.saveAndFlush(Session.builder().sessionId("s1").systemKey(SYSTEM)
                .producer("mobile-ai-bank-agent").startTime(from).build());
        answers.saveAndFlush(AnswerPresented.builder().eventId("show-a1").sessionId("s1").turnId("t1")
                .answerId("a1").userIdHash(OWNER).answerStatus("completed")
                .presentedAt(closed.minusSeconds(5)).build());
        AnswerFeedback first = feedback.saveAndFlush(AnswerFeedback.builder().sessionId("s1").answerId("a1")
                .userIdHash(OWNER).rating("satisfied").createdAt(votedAt).updatedAt(votedAt).build());

        assertLikeShare(read("QLT-031", from, closed), 1.0, 1.0);
        assertThat(writes.submitSatisfaction("s1", "a1", "unsatisfied", "edit")).isTrue();
        feedback.flush();
        assertLikeShare(read("QLT-031", from, closed), 1.0, 1.0);
        assertThat(read("QLT-021", from, closed).points()).last().extracting(MetricPoint::value).isEqualTo(1.0);
        assertThat(read("QLT-022", from, closed).points()).last().extracting(MetricPoint::value).isEqualTo(0.0);

        Instant changedAt = feedback.findById(first.getId()).orElseThrow().getUpdatedAt();
        assertLikeShare(read("QLT-031", from, changedAt.plusSeconds(2)), 0.0, 0.0);
        assertThat(writes.submitSatisfaction("s1", "a1", "unsatisfied", "another reason")).isTrue();
        feedback.flush();
        assertThat(feedback.findById(first.getId()).orElseThrow().getUpdatedAt()).isEqualTo(changedAt);
        assertThat(feedback.findRevisionsForFeedbackCreatedBetween(from, changedAt.plusSeconds(2))).hasSize(1);
    }

    private MetricQueryResult read(String metricId, Instant from, Instant to) {
        var query = catalog.governQuery(metricId, null, from, to, "5m", Map.of())
                .withSystemKey(SYSTEM).withGrantedSystemKeys(List.of(SYSTEM));
        return new SatisfactionFunnelQueryAdapter(sessions, turns, feedback, answers, catalog,
                Clock.fixed(to, ZoneOffset.UTC), Duration.ofMinutes(10)).query(query);
    }

    private static void assertLikeShare(MetricQueryResult result, double share, double likes) {
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).last().satisfies(point -> {
            assertThat(point.value()).isEqualTo(share);
            assertThat(point.count()).isEqualTo(1.0);
            assertThat(point.sum()).isEqualTo(likes);
        });
    }
}
