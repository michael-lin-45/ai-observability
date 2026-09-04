package com.observability.metrics;

import com.observability.model.Session;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SatisfactionFunnelQueryTest {

    private static final Instant T0 = Instant.parse("2026-09-04T10:00:00Z");

    @Test
    void likeRateIsSatisfiedOverRatedSessions() {
        MetricQueryResult result = SatisfactionFunnelQuery.evaluate(
                query("QLT-021", "ai.agent.feedback.thumb.up.rate"),
                List.of(
                        session("s-up-1", "satisfied", T0.minusSeconds(40)),
                        session("s-up-2", "satisfied", T0.minusSeconds(30)),
                        session("s-down", "unsatisfied", T0.minusSeconds(20)),
                        session("s-neutral", "neutral", T0.minusSeconds(10)),
                        session("s-blank", null, T0.minusSeconds(5))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("satisfaction");
        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(0.5);
    }

    @Test
    void dislikeRateIsUnsatisfiedOverRatedSessions() {
        MetricQueryResult result = SatisfactionFunnelQuery.evaluate(
                query("QLT-022", "ai.agent.feedback.thumb.down.rate"),
                List.of(
                        session("s-up", "satisfied", T0.minusSeconds(40)),
                        session("s-down", "unsatisfied", T0.minusSeconds(20)),
                        session("s-neutral", "neutral", T0.minusSeconds(10))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value())
                .isEqualTo(1.0 / 3.0);
    }

    @Test
    void emptyRatedDenominatorIsNoData() {
        MetricQueryResult result = SatisfactionFunnelQuery.evaluate(
                query("QLT-021", "ai.agent.feedback.thumb.up.rate"),
                List.of(session("s-blank", null, T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    private static MetricQuery query(String metricId, String canonicalName) {
        return new MetricQuery(
                metricId,
                canonicalName,
                T0.minus(Duration.ofMinutes(5)),
                T0,
                "5m",
                java.util.Map.of());
    }

    private static Session session(String sessionId, String rating, Instant lastActivity) {
        return Session.builder()
                .sessionId(sessionId)
                .userId("user-" + sessionId)
                .channel("app")
                .startTime(lastActivity)
                .endTime(lastActivity)
                .satisfactionRating(rating)
                .status("completed")
                .build();
    }
}
