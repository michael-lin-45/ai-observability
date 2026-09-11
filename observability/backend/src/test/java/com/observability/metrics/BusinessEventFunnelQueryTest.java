package com.observability.metrics;

import com.observability.model.BusinessEvent;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessEventFunnelQueryTest {

    private static final Instant T0 = Instant.parse("2026-09-03T10:00:00Z");

    @Test
    void countsDistinctPageViewUsersAndExcludesTestTraffic() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("USG-001", "ai.agent.access.user.count"),
                List.of(
                        event("mbank_page_view", "user-a", T0.minusSeconds(30)),
                        event("mbank_page_view", "user-a", T0.minusSeconds(10)),
                        event("mbank_page_view", "user-b", T0.minusSeconds(20)),
                        event("mbank_page_view", "test-bot", T0.minusSeconds(15)),
                        event("mbank_page_view", "ui-user-ephemeral-1", T0.minusSeconds(12))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("business-event");
        assertThat(result.points()).isNotEmpty();
        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(2.0);
    }

    @Test
    void firstVisitCountsOnlyUsersWhoseEarliestPageViewIsInWindow() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("USG-008", "ai.agent.access.new_user.count"),
                List.of(
                        event("mbank_page_view", "old-user", T0.minus(Duration.ofHours(2))),
                        event("mbank_page_view", "old-user", T0.minusSeconds(20)),
                        event("mbank_page_view", "new-user", T0.minusSeconds(40))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(1.0);
    }

    @Test
    void channelUvEmitsOnePointPerChannel() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("USG-011", "ai.agent.access.user.count.by_channel"),
                List.of(
                        event("mbank_page_view", "user-a", T0.minusSeconds(30), "app"),
                        event("mbank_page_view", "user-b", T0.minusSeconds(20), "web")),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points()).extracting(point -> point.tags().get("channel"))
                .containsExactlyInAnyOrder("app", "web");
        assertThat(result.points()).allMatch(point -> point.value() == 1.0);
    }

    @Test
    void activationRateIsQuestionUsersOverVisitUsers() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("USG-006", "ai.agent.question.user.ratio"),
                List.of(
                        event("mbank_page_view", "user-a", T0.minusSeconds(40)),
                        event("mbank_page_view", "user-b", T0.minusSeconds(30)),
                        event("mbank_question_submit", "user-a", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(0.5);
    }

    @Test
    void viewsPerUserAndQuestionsPerUserUseDistinctDenominators() {
        MetricQueryResult views = BusinessEventFunnelQuery.evaluate(
                query("USG-016", "ai.agent.access.page.per_user"),
                List.of(
                        event("mbank_page_view", "user-a", T0.minusSeconds(40)),
                        event("mbank_page_view", "user-a", T0.minusSeconds(30)),
                        event("mbank_page_view", "user-b", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));
        MetricQueryResult questions = BusinessEventFunnelQuery.evaluate(
                query("USG-017", "ai.agent.question.per_user"),
                List.of(
                        event("mbank_question_submit", "user-a", T0.minusSeconds(40)),
                        event("mbank_question_submit", "user-a", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(views.points().get(views.points().size() - 1).value()).isEqualTo(1.5);
        assertThat(questions.points().get(questions.points().size() - 1).value()).isEqualTo(2.0);
    }

    @Test
    void completionAndCancelRatesUseSessionStartAsDenominator() {
        BusinessEvent startA = event("mbank_session_start", "user-a", T0.minusSeconds(50));
        BusinessEvent startB = event("mbank_session_start", "user-b", T0.minusSeconds(45));
        BusinessEvent completeA = event("mbank_session_complete", "user-a", T0.minusSeconds(10));
        BusinessEvent cancelledB = event("mbank_turn_client_timing", "user-b", T0.minusSeconds(12));
        cancelledB.setResult("cancelled");

        MetricQueryResult completion = BusinessEventFunnelQuery.evaluate(
                query("USG-014", "ai.agent.session.completion.rate"),
                List.of(startA, startB, completeA, cancelledB),
                T0,
                Duration.ofMinutes(10));
        MetricQueryResult cancel = BusinessEventFunnelQuery.evaluate(
                query("USG-015", "ai.agent.session.cancel.rate"),
                List.of(startA, startB, completeA, cancelledB),
                T0,
                Duration.ofMinutes(10));

        assertThat(completion.points().get(completion.points().size() - 1).value()).isEqualTo(0.5);
        assertThat(cancel.points().get(cancel.points().size() - 1).value()).isEqualTo(0.5);
    }

    @Test
    void suggestionClicksIgnoreLegacyCardClicksAndCountPromptEvents() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("BUS-007", "ai.agent.suggestion.prompt.click.count"),
                List.of(
                        event("mbank_card_click", "user-a", T0.minusSeconds(40)),
                        suggestion("mbank_suggestion_click", "s-1", "e-1", "user-a", T0.minusSeconds(30)),
                        suggestion("mbank_suggestion_click", "s-2", "e-2", "user-a", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(2.0);
    }

    @Test
    void suggestionRateUsesDistinctImpressionsAsDenominator() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("BUS-008", "ai.agent.suggestion.prompt.click.rate"),
                List.of(
                        suggestion("mbank_suggestion_impression", "s-1", "e-1", "user-a", "session-a", T0.minusSeconds(40)),
                        suggestion("mbank_suggestion_impression", "s-1", "e-1", "user-a", "session-a", T0.minusSeconds(39)),
                        suggestion("mbank_suggestion_impression", "s-2", "e-2", "user-a", "session-a", T0.minusSeconds(30)),
                        suggestion("mbank_suggestion_impression", "s-3", "e-3", "user-a", "session-a", T0.minusSeconds(20)),
                        suggestion("mbank_suggestion_impression", "s-1", "e-1", "user-b", "session-b", T0.minusSeconds(19)),
                        suggestion("mbank_suggestion_click", "s-1", "e-1", "user-a", "session-a", T0.minusSeconds(10)),
                        suggestion("mbank_suggestion_click", "s-2", "e-2", "user-a", "session-a", T0.minusSeconds(5))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(2.0 / 4.0);
    }

    @Test
    void suggestionCountReturnsZeroWhenPromptsWereShownButNeverClicked() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("BUS-007", "ai.agent.suggestion.prompt.click.count"),
                List.of(suggestion("mbank_suggestion_impression", "s-1", "e-1", "user-a", T0.minusSeconds(10))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points().get(result.points().size() - 1).value()).isZero();
    }

    @Test
    void fallbackAndChitchatCountOncePerTurnAndRateUsesAllTerminalTurns() {
        MetricQueryResult count = BusinessEventFunnelQuery.evaluate(
                query("BUS-002", "ai.agent.fallback_or_chitchat.count"),
                List.of(
                        outcome("t-1", "fallback", T0.minusSeconds(40)),
                        outcome("t-1", "fallback", T0.minusSeconds(39)),
                        outcome("t-2", "chitchat", T0.minusSeconds(30)),
                        outcome("t-3", "completed", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));
        MetricQueryResult rate = BusinessEventFunnelQuery.evaluate(
                query("BUS-003", "ai.agent.fallback_or_chitchat.rate"),
                List.of(
                        outcome("t-1", "fallback", T0.minusSeconds(40)),
                        outcome("t-1", "fallback", T0.minusSeconds(39)),
                        outcome("t-2", "chitchat", T0.minusSeconds(30)),
                        outcome("t-3", "completed", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(count.points().get(count.points().size() - 1).value()).isEqualTo(2.0);
        assertThat(rate.points().get(rate.points().size() - 1).value()).isEqualTo(2.0 / 3.0);
    }

    @Test
    void cancelledAndErrorTurnsDoNotEnterFallbackCohort() {
        MetricQueryResult count = BusinessEventFunnelQuery.evaluate(
                query("BUS-002", "ai.agent.fallback_or_chitchat.count"),
                List.of(
                        outcome("t-1", "fallback", T0.minusSeconds(40)),
                        outcome("t-2", "cancelled", T0.minusSeconds(30)),
                        outcome("t-3", "error", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));
        MetricQueryResult rate = BusinessEventFunnelQuery.evaluate(
                query("BUS-003", "ai.agent.fallback_or_chitchat.rate"),
                List.of(
                        outcome("t-1", "fallback", T0.minusSeconds(40)),
                        outcome("t-2", "cancelled", T0.minusSeconds(30)),
                        outcome("t-3", "error", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(count.points().get(count.points().size() - 1).value()).isEqualTo(1.0);
        assertThat(rate.points().get(rate.points().size() - 1).value()).isEqualTo(1.0);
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

    private static BusinessEvent event(String type, String userId, Instant createdAt) {
        return event(type, userId, createdAt, "app");
    }

    private static BusinessEvent event(String type, String userId, Instant createdAt, String channel) {
        BusinessEvent event = new BusinessEvent();
        event.setEventType(type);
        event.setUserId(userId);
        event.setSessionId("session-" + userId);
        event.setChannel(channel);
        event.setCreatedAt(createdAt);
        return event;
    }

    private static BusinessEvent suggestion(
            String type, String suggestionId, String exposureId, String userId, Instant createdAt) {
        BusinessEvent event = event(type, userId, createdAt);
        event.setSuggestionId(suggestionId);
        event.setExposureId(exposureId);
        event.setEventId(type + "-" + exposureId + "-" + createdAt.getEpochSecond());
        return event;
    }

    private static BusinessEvent suggestion(
            String type, String suggestionId, String exposureId, String userId, String sessionId, Instant createdAt) {
        BusinessEvent event = suggestion(type, suggestionId, exposureId, userId, createdAt);
        event.setSessionId(sessionId);
        return event;
    }

    private static BusinessEvent outcome(String turnId, String result, Instant createdAt) {
        BusinessEvent event = event("mbank_turn_outcome", "user-a", createdAt);
        event.setTurnId(turnId);
        event.setResult(result);
        event.setEventId("outcome-" + turnId + "-" + createdAt.getEpochSecond());
        return event;
    }
}
