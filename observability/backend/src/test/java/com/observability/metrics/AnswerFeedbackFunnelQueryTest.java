package com.observability.metrics;

import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerFeedbackFunnelQueryTest {

    private static final Instant T0 = Instant.parse("2026-09-04T10:00:00Z");

    @Test
    void thumbCountsUseFinalAnswerStateAndDoNotReturnRates() {
        List<AnswerPresented> answers = List.of(
                answer("s-1", "a-1", "user-hash", T0.minusSeconds(40)),
                answer("s-1", "a-2", "user-hash", T0.minusSeconds(30)),
                answer("s-2", "a-3", "other-user", T0.minusSeconds(20)));
        List<AnswerFeedback> feedback = List.of(
                feedback("s-1", "a-1", "user-hash", "satisfied", T0.minusSeconds(15)),
                feedback("s-1", "a-1", "user-hash", "unsatisfied", T0.minusSeconds(10)),
                feedback("s-1", "a-2", "user-hash", "satisfied", T0.minusSeconds(5)),
                feedback("s-2", "a-3", "other-user", "neutral", T0.minusSeconds(4)));

        MetricQueryResult up = AnswerFeedbackFunnelQuery.evaluate(
                query("QLT-021"), answers, feedback, T0, Duration.ofMinutes(10));
        MetricQueryResult down = AnswerFeedbackFunnelQuery.evaluate(
                query("QLT-022"), answers, feedback, T0, Duration.ofMinutes(10));

        assertThat(up.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(up.points()).last().extracting(MetricPoint::value).isEqualTo(1.0);
        assertThat(down.points()).last().extracting(MetricPoint::value).isEqualTo(1.0);
    }

    @Test
    void coverageUsesAnswerDenominatorAndReturnsZeroWhenNoAnswerIsRated() {
        List<AnswerPresented> answers = List.of(
                answer("s-1", "a-1", "user-hash", T0.minusSeconds(40)),
                answer("s-1", "a-2", "user-hash", T0.minusSeconds(30)),
                answer("s-1", "a-3", "user-hash", T0.minusSeconds(20)),
                answer("s-1", "a-4", "user-hash", T0.minusSeconds(10)));
        List<AnswerFeedback> feedback = List.of(
                feedback("s-1", "a-1", "user-hash", "satisfied", T0.minusSeconds(5)),
                feedback("s-1", "a-2", "user-hash", "unsatisfied", T0.minusSeconds(4)),
                feedback("s-1", "a-2", "user-hash", "satisfied", T0.minusSeconds(3)));

        MetricQueryResult result = AnswerFeedbackFunnelQuery.evaluate(
                query("QLT-023"), answers, feedback, T0, Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).last().extracting(MetricPoint::value).isEqualTo(0.5);

        MetricQueryResult noFeedback = AnswerFeedbackFunnelQuery.evaluate(
                query("QLT-023"), answers, List.of(), T0, Duration.ofMinutes(10));
        assertThat(noFeedback.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(noFeedback.points()).last().extracting(MetricPoint::value).isEqualTo(0.0);
    }

    @Test
    void noPresentedAnswerFactsRemainNoData() {
        MetricQueryResult result = AnswerFeedbackFunnelQuery.evaluate(
                query("QLT-023"), List.of(), List.of(), T0, Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void likeShareCountsFinalVotesAndLeavesUnratedCohortsEmpty() {
        var from = T0.minusSeconds(300);
        var answers = List.of(answer("s", "a", "u", from.plusSeconds(10)),
                answer("s", "b", "u", from.plusSeconds(11)), answer("s", "c", "u", from.plusSeconds(12)));
        var query = queryWindow("QLT-031", from, T0);
        var votes = List.of(feedback("s", "a", "u", "unsatisfied", from.plusSeconds(20)),
                feedback("s", "a", "u", "satisfied", from.plusSeconds(21)),
                feedback("s", "b", "u", "unsatisfied", from.plusSeconds(22)));
        var result = AnswerFeedbackFunnelQuery.evaluate(query, answers, votes, T0, Duration.ofHours(1));
        assertThat(result.points()).last().satisfies(point -> {
            assertThat(point.value()).isEqualTo(0.5);
            assertThat(point.count()).isEqualTo(2.0);
            assertThat(point.sum()).isEqualTo(1.0);
        });
        assertThat(AnswerFeedbackFunnelQuery.evaluate(query, answers, List.of(), T0, Duration.ofHours(1)).status())
                .isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test
    void likeShareDoesNotReturnAnEarlierRatioWhenNoFinalVotesRemain() {
        var query = queryWindow("QLT-031", T0.minusSeconds(600), T0);
        var shown = answer("s", "a", "u", T0.minusSeconds(590));
        var earlierLike = feedback("s", "a", "u", "satisfied", T0.minusSeconds(580));
        var finalNeutral = feedback("s", "a", "u", "neutral", T0.minusSeconds(20));

        var result = AnswerFeedbackFunnelQuery.evaluate(query, List.of(shown), List.of(earlierLike, finalNeutral),
                T0, Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void likeShareFreshnessTracksAnUpdatedNeutralRatingThatCanRemoveAVote() {
        var query = queryWindow("QLT-031", T0.minusSeconds(1800), T0);
        var shown = List.of(answer("s", "like", "u", T0.minusSeconds(1700)),
                answer("s", "changed", "u", T0.minusSeconds(1600)),
                answer("s", "initial-neutral", "u", T0.minusSeconds(15)));
        var oldLike = feedback("s", "like", "u", "satisfied", T0.minusSeconds(1500));
        var changed = feedback("s", "changed", "u", "neutral", T0.minusSeconds(1400));
        changed.setUpdatedAt(T0.minusSeconds(30));
        var initialNeutral = feedback("s", "initial-neutral", "u", "neutral", T0.minusSeconds(10));

        var result = AnswerFeedbackFunnelQuery.evaluate(query, shown, List.of(oldLike, changed, initialNeutral),
                T0, Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.sourceUpdatedAt()).isEqualTo(T0.minusSeconds(30));
        assertThat(result.points()).last().satisfies(point -> {
            assertThat(point.value()).isEqualTo(1.0);
            assertThat(point.count()).isEqualTo(1.0);
        });
    }

    @Test
    void coverageUsesTheWholeSelectedPeriodWhenLatestBucketHasNoFeedback() {
        List<AnswerPresented> answers = List.of(
                answer("s-1", "a-1", "user-hash", T0.minus(Duration.ofMinutes(14))),
                answer("s-1", "a-2", "user-hash", T0.minus(Duration.ofMinutes(12))),
                answer("s-1", "a-3", "user-hash", T0.minus(Duration.ofMinutes(8))),
                answer("s-1", "a-4", "user-hash", T0.minus(Duration.ofMinutes(2))));
        List<AnswerFeedback> feedback = List.of(
                feedback("s-1", "a-1", "user-hash", "satisfied", T0.minus(Duration.ofMinutes(2))),
                feedback("s-1", "a-2", "user-hash", "unsatisfied", T0.minus(Duration.ofMinutes(1))));

        MetricQueryResult result = AnswerFeedbackFunnelQuery.evaluate(
                queryWindow("QLT-023", T0.minus(Duration.ofMinutes(15)), T0),
                answers,
                feedback,
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points()).isNotEmpty();
        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(0.5);
    }

    @Test
    void countsApplyLateFinalVotesOnceAndIncludeThePartialLastBucket() {
        Instant from = T0.minusSeconds(720);
        List<AnswerPresented> answers = List.of(
                answer("s-1", "old", "user-hash", from.minusSeconds(1)),
                answer("s-1", "first", "user-hash", T0.minusSeconds(660)),
                answer("s-1", "last", "user-hash", T0.minusSeconds(60)));
        List<AnswerFeedback> feedback = List.of(
                feedback("s-1", "old", "user-hash", "satisfied", T0.minusSeconds(580)),
                feedback("s-1", "first", "user-hash", "unsatisfied", T0.minusSeconds(620)),
                feedback("s-1", "first", "user-hash", "satisfied", T0.minusSeconds(40)),
                feedback("s-1", "last", "user-hash", "satisfied", T0.minusSeconds(30)));

        var up = AnswerFeedbackFunnelQuery.evaluate(queryWindow("QLT-021", from, T0),
                answers, feedback, T0, Duration.ofMinutes(10));
        var down = AnswerFeedbackFunnelQuery.evaluate(queryWindow("QLT-022", from, T0),
                answers, feedback, T0, Duration.ofMinutes(10));
        var coverage = AnswerFeedbackFunnelQuery.evaluate(queryWindow("QLT-023", from, T0),
                answers, feedback, T0, Duration.ofMinutes(10));

        assertThat(up.points()).extracting(MetricPoint::value).containsExactly(1.0, 1.0);
        assertThat(down.points()).extracting(MetricPoint::value).containsExactly(0.0, 0.0);
        assertThat(coverage.points()).last().extracting(MetricPoint::value).isEqualTo(1.0);
    }

    private static MetricQuery query(String metricId) {
        return new MetricQuery(metricId, "ai.agent.feedback.coverage.rate",
                T0.minus(Duration.ofMinutes(5)), T0, "5m", java.util.Map.of());
    }

    private static MetricQuery queryWindow(String metricId, Instant from, Instant to) {
        return new MetricQuery(metricId, "ai.agent.feedback.coverage.rate",
                from, to, "5m", java.util.Map.of());
    }

    private static AnswerPresented answer(
            String sessionId, String answerId, String userHash, Instant timestamp) {
        return AnswerPresented.builder()
                .sessionId(sessionId)
                .turnId(answerId)
                .answerId(answerId)
                .userIdHash(userHash)
                .answerStatus("COMPLETED")
                .presentedAt(timestamp)
                .build();
    }

    private static AnswerFeedback feedback(
            String sessionId, String answerId, String userHash, String rating, Instant createdAt) {
        return AnswerFeedback.builder()
                .sessionId(sessionId)
                .answerId(answerId)
                .userIdHash(userHash)
                .rating(rating)
                .createdAt(createdAt)
                .updatedAt(createdAt)
                .build();
    }
}
