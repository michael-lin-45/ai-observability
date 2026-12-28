package com.observability.metrics;

import com.observability.model.BusinessEvent;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessEventFunnelQueryTest {

    private static final Instant T0 = Instant.parse("2026-09-03T10:00:00Z");

    @Test
    void searchClickCannotMatchAnExposureFromAnotherSearch() {
        BusinessEvent shown = cardEvent("mbank_result_card_impression", 0, T0.minusSeconds(30));
        BusinessEvent clicked = cardEvent("mbank_result_card_click", 0, T0.minusSeconds(30));
        clicked.setSearchId("search-OTHER");
        assertThat(lastValue("BUS-017", List.of(shown, clicked))).isEqualTo(0.0);
    }

    @Test
    void settledTurnLedgerRowsNeverInflateBusinessOutcomeDenominators() {
        // 业务终态（BUS-002/003、QLT-027）与闭合账本是两条事实流：
        // 闭合账本行带确定性 result 与不透明 run 身份，若混入业务分母，同一轮会被计两次。
        BusinessEvent question = event("mbank_question_submit", "user-a", T0.minusSeconds(60));
        question.setTurnId("turn-1");
        BusinessEvent businessOutcome = event("mbank_turn_outcome", "user-a", T0.minusSeconds(30));
        businessOutcome.setTurnId("turn-1");
        businessOutcome.setResult("fallback");
        businessOutcome.setOutcomeReason("UNABLE_TO_ANSWER");

        BusinessEvent settledLedger = event("mbank_turn_outcome", "user-a", T0.minusSeconds(20));
        settledLedger.setTurnId("settled-run-9");
        settledLedger.setResult("completed");
        settledLedger.setSource("settled-turn-push");
        settledLedger.setTechnicalOutcome("SUCCESS");
        settledLedger.setInferenceStatus("ENTERED");

        // 兜底率只看被受理的那 1 轮：1/1 = 100%，闭合账本行不参与。
        assertThat(lastValue("BUS-003", List.of(question, businessOutcome, settledLedger))).isEqualTo(1.0);
    }

    @Test
    void uvMetricsReturnNoDataWhenThereAreNoCountablePageViews() {
        MetricQueryResult users = BusinessEventFunnelQuery.evaluate(
                query("USG-001", "ai.agent.access.user.count"),
                List.of(),
                T0,
                Duration.ofMinutes(10));
        MetricQueryResult newUsers = BusinessEventFunnelQuery.evaluate(
                query("USG-008", "ai.agent.access.new.user.count"),
                List.of(event("mbank_page_view", "test-bot", T0.minusSeconds(10))),
                T0,
                Duration.ofMinutes(10));

        assertThat(users.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(users.points()).isEmpty();
        assertThat(newUsers.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(newUsers.points()).isEmpty();
    }

    @Test
    void rollingWindowUsesLatestSourceEventForFreshnessRatherThanEvaluationTime() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                new MetricQuery(
                        "USG-001", "ai.agent.access.user.count",
                        T0.minus(Duration.ofHours(1)), T0, "1h", java.util.Map.of()),
                List.of(event("mbank_page_view", "user-a", T0.minus(Duration.ofMinutes(59)))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points()).isNotEmpty();
        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.freshnessSeconds()).isEqualTo(59 * 60);
        assertThat(result.sourceUpdatedAt()).isEqualTo(T0.minus(Duration.ofMinutes(59)));
    }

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
    void selectedPeriodUvDoesNotResetToTheLastRollingFiveMinuteBucket() {
        MetricQuery resultQuery = queryWindow(
                "USG-001", "ai.agent.access.user.count",
                T0.minus(Duration.ofMinutes(10)), T0);
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                resultQuery,
                List.of(
                        event("mbank_page_view", "user-a", T0.minus(Duration.ofMinutes(7))),
                        event("mbank_page_view", "user-b", T0.minus(Duration.ofMinutes(2)))),
                T0,
                Duration.ofMinutes(10));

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
    void activationRateIntersectsQuestionUsersWithTheVisitCohort() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("USG-006", "ai.agent.funnel.visit.to.ask.rate"),
                List.of(
                        event("mbank_page_view", "user-a", T0.minusSeconds(40)),
                        event("mbank_question_submit", "user-b", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value()).isZero();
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
    void questionsPerUserUsesTheSelectedPeriodInsteadOfAddingRollingBuckets() {
        MetricQuery query = queryWindow(
                "USG-017", "ai.agent.question.per_user",
                T0.minus(Duration.ofMinutes(10)), T0);
        BusinessEvent first = event(
                "mbank_question_submit", "user-a", T0.minus(Duration.ofMinutes(7)));
        first.setTurnId("turn-1");
        BusinessEvent second = event(
                "mbank_question_submit", "user-a", T0.minus(Duration.ofMinutes(2)));
        second.setTurnId("turn-2");

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query, List.of(first, second), T0, Duration.ofMinutes(10));

        assertThat(result.points()).isNotEmpty();
        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(2.0);
    }

    @Test
    void businessStartCountUsesUniqueFlowsAcrossTheSelectedPeriod() {
        MetricQuery query = queryWindow(
                "BUS-018", "ai.agent.business.guide.count",
                T0.minus(Duration.ofMinutes(10)), T0);
        BusinessEvent clickFirst = cardEvent(
                "mbank_result_card_click", 1, T0.minus(Duration.ofMinutes(8)));
        BusinessEvent first = flowEvent(
                "mbank_business_flow_started", 1, T0.minus(Duration.ofMinutes(7)));
        BusinessEvent clickSecond = cardEvent(
                "mbank_result_card_click", 2, T0.minus(Duration.ofMinutes(3)));
        BusinessEvent second = flowEvent(
                "mbank_business_flow_started", 2, T0.minus(Duration.ofMinutes(2)));

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query, List.of(clickFirst, first, clickSecond, second), T0, Duration.ofMinutes(10));

        assertThat(result.points()).isNotEmpty();
        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(2.0);
    }

    @Test
    void viewsPerUserExcludesTestTrafficFromTheNumerator() {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("USG-016", "ai.agent.access.page.per_user"),
                List.of(
                        event("mbank_page_view", "user-a", T0.minusSeconds(40)),
                        event("mbank_page_view", "test-bot", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(1.0);
    }

    @Test
    void questionsPerUserDeduplicatesRepeatedEventsForTheSameTurn() {
        BusinessEvent first = event("mbank_question_submit", "user-a", T0.minusSeconds(40));
        first.setTurnId("turn-1");
        BusinessEvent retry = event("mbank_question_submit", "user-a", T0.minusSeconds(20));
        retry.setTurnId("turn-1");

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("USG-017", "ai.agent.ask.per_user"),
                List.of(first, retry),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(1.0);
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
    void completionAndCancelRatesIntersectTerminalSessionsWithStartedSessions() {
        BusinessEvent startA = event("mbank_session_start", "user-a", T0.minusSeconds(50));
        BusinessEvent startB = event("mbank_session_start", "user-b", T0.minusSeconds(45));
        BusinessEvent completeC = event("mbank_session_complete", "user-c", T0.minusSeconds(20));
        BusinessEvent cancelledC = event("mbank_turn_client_timing", "user-c", T0.minusSeconds(10));
        cancelledC.setResult("cancelled");

        MetricQueryResult completion = BusinessEventFunnelQuery.evaluate(
                query("USG-014", "ai.agent.session.completion.rate"),
                List.of(startA, startB, completeC),
                T0,
                Duration.ofMinutes(10));
        MetricQueryResult cancel = BusinessEventFunnelQuery.evaluate(
                query("USG-015", "ai.agent.session.cancel.rate"),
                List.of(startA, startB, cancelledC),
                T0,
                Duration.ofMinutes(10));

        assertThat(completion.points().get(completion.points().size() - 1).value()).isZero();
        assertThat(cancel.points().get(cancel.points().size() - 1).value()).isZero();
    }

    @Test
    void cancelRateExcludesSessionsThatAlreadyCompleted() {
        BusinessEvent start = event("mbank_session_start", "user-a", T0.minusSeconds(50));
        BusinessEvent complete = event("mbank_session_complete", "user-a", T0.minusSeconds(30));
        BusinessEvent cancelledLaterTurn = event("mbank_turn_client_timing", "user-a", T0.minusSeconds(10));
        cancelledLaterTurn.setResult("cancelled");

        MetricQueryResult cancel = BusinessEventFunnelQuery.evaluate(
                query("USG-015", "ai.agent.session.cancel.rate"),
                List.of(start, complete, cancelledLaterTurn),
                T0,
                Duration.ofMinutes(10));

        assertThat(cancel.points().get(cancel.points().size() - 1).value()).isZero();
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
                        suggestion("mbank_suggestion_click", "s-2", "e-2", "user-a", "session-a", T0.minusSeconds(5)),
                        suggestion("mbank_suggestion_click", "s-2", "e-2", "user-a", "session-a", T0.minusSeconds(4)),
                        suggestion("mbank_suggestion_click", "s-3", "e-3", "user-b", "session-a", T0.minusSeconds(3))),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(3.0 / 4.0);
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
                query("BUS-002", "ai.agent.fallback.count"),
                List.of(
                        outcome("t-1", "fallback", T0.minusSeconds(40)),
                        outcome("t-1", "fallback", T0.minusSeconds(39)),
                        outcome("t-2", "chitchat", T0.minusSeconds(30)),
                        outcome("t-3", "completed", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));
        MetricQueryResult rate = BusinessEventFunnelQuery.evaluate(
                query("BUS-003", "ai.agent.fallback.rate"),
                List.of(
                        outcome("t-1", "fallback", T0.minusSeconds(40)),
                        outcome("t-1", "fallback", T0.minusSeconds(39)),
                        outcome("t-2", "chitchat", T0.minusSeconds(30)),
                        outcome("t-3", "completed", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(count.points().get(count.points().size() - 1).value()).isEqualTo(1.0);
        assertThat(rate.points().get(rate.points().size() - 1).value()).isEqualTo(1.0 / 3.0);
        var split = List.of(outcome("a", "fallback", T0.minusSeconds(8)), outcome("b", "chitchat", T0.minusSeconds(6)),
                outcome("c", "chitchat", T0.minusSeconds(5)), outcome("d", "completed", T0.minusSeconds(4)));
        assertThat(lastValue("BUS-022", split)).isEqualTo(2);
        assertThat(lastValue("BUS-023", split)).isEqualTo(0.5);
        assertThat(lastValue("BUS-003", split)).isEqualTo(0.25);
    }

    @Test
    void cancelledAndErrorTurnsDoNotEnterFallbackCohort() {
        MetricQueryResult count = BusinessEventFunnelQuery.evaluate(
                query("BUS-002", "ai.agent.fallback.count"),
                List.of(
                        outcome("t-1", "fallback", T0.minusSeconds(40)),
                        outcome("t-2", "cancelled", T0.minusSeconds(30)),
                        outcome("t-3", "error", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));
        MetricQueryResult rate = BusinessEventFunnelQuery.evaluate(
                query("BUS-003", "ai.agent.fallback.rate"),
                List.of(
                        outcome("t-1", "fallback", T0.minusSeconds(40)),
                        outcome("t-2", "cancelled", T0.minusSeconds(30)),
                        outcome("t-3", "error", T0.minusSeconds(20))),
                T0,
                Duration.ofMinutes(10));

        assertThat(count.points().get(count.points().size() - 1).value()).isEqualTo(1.0);
        assertThat(rate.points().get(rate.points().size() - 1).value()).isEqualTo(1.0);
    }

    @Test
    void cardFunnelMatchesFiveHundredSeventyFiveSeventyTwentyOneExample() {
        List<BusinessEvent> events = new ArrayList<>();
        for (int index = 0; index < 500; index++) {
            events.add(cardEvent("mbank_result_card_impression", index, T0.minusSeconds(240)));
        }
        for (int index = 0; index < 75; index++) {
            events.add(cardEvent("mbank_result_card_click", index, T0.minusSeconds(180)));
        }
        for (int index = 0; index < 70; index++) {
            BusinessEvent started = flowEvent("mbank_business_flow_started", index, T0.minusSeconds(120));
            started.setUserId("user-" + (index % 40));
            events.add(started);
        }
        for (int index = 0; index < 21; index++) {
            BusinessEvent completed = flowEvent("mbank_business_flow_completed", index, T0.minusSeconds(60));
            completed.setResult(index % 2 == 0 ? "SUCCESS" : "ACCEPTED");
            events.add(completed);
        }

        assertThat(lastValue("BUS-017", events)).isEqualTo(0.15);
        assertThat(lastValue("BUS-018", events)).isEqualTo(70.0);
        assertThat(lastValue("BUS-009", events)).isEqualTo(40.0);
        assertThat(lastValue("BUS-012", events)).isEqualTo(0.30);
    }

    @Test
    void boundCardsWithoutSearchExposureDoNotEnterBus017() {
        List<BusinessEvent> events = List.of(
                boundCard("mbank_result_card_impression", "card-a", T0.minusSeconds(40)),
                boundCard("mbank_result_card_impression", "card-b", T0.minusSeconds(30)),
                boundCard("mbank_result_card_click", "card-a", T0.minusSeconds(20)));

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("BUS-017", "ai.agent.search.result.card.click.rate"),
                events, T0, Duration.ofMinutes(10));
        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void searchResultExposuresInOneTurnStaySeparate() {
        List<BusinessEvent> events = List.of(
                cardEvent("mbank_result_card_impression", 0, T0.minusSeconds(40)),
                cardEvent("mbank_result_card_impression", 1, T0.minusSeconds(30)),
                cardEvent("mbank_result_card_click", 0, T0.minusSeconds(20)));

        assertThat(lastValue("BUS-017", events)).isEqualTo(0.5);
    }

    @Test
    void searchResultClickRateMatchesAndDeduplicatesAcrossBuckets() {
        Instant from = T0.minus(Duration.ofMinutes(10));
        List<BusinessEvent> events = List.of(
                cardEvent("mbank_result_card_impression", 0, from.plusSeconds(390)),
                cardEvent("mbank_result_card_impression", 0, from.plusSeconds(240)),
                cardEvent("mbank_result_card_impression", 0, from.plusSeconds(241)),
                cardEvent("mbank_result_card_impression", 1, from.plusSeconds(242)),
                cardEvent("mbank_result_card_click", 0, from.plusSeconds(360)),
                cardEvent("mbank_result_card_click", 0, from.plusSeconds(361)),
                cardEvent("mbank_result_card_click", 2, from.plusSeconds(362)));

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                queryWindow("BUS-017", "ai.agent.search.result.card.click.rate", from, T0),
                events, T0, Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).extracting(MetricPoint::value).containsExactly(0.0, 0.5);
        // ratio() sets count=denominator so multi-system rollup can weight each system's ratio (0835770eb).
        assertThat(result.points()).extracting(MetricPoint::count).containsExactly(2.0, 2.0);
    }

    @Test
    void searchResultClickRateRequiresAStrictlyEarlierEligibleExposure() {
        Instant from = T0.minus(Duration.ofMinutes(10));
        BusinessEvent ineligibleExposure = cardEvent("mbank_result_card_impression", 0, from.plusSeconds(60));
        ineligibleExposure.setCardType("balance");
        List<BusinessEvent> events = List.of(
                cardEvent("mbank_result_card_impression", 0, from.plusSeconds(360)),
                ineligibleExposure,
                cardEvent("mbank_result_card_click", 0, from.plusSeconds(240)),
                cardEvent("mbank_result_card_impression", 1, from.plusSeconds(370)),
                cardEvent("mbank_result_card_click", 1, from.plusSeconds(370)));

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                queryWindow("BUS-017", "ai.agent.search.result.card.click.rate", from, T0),
                events, T0, Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).extracting(MetricPoint::value).containsExactly(0.0);
    }

    @Test
    void searchResultClickRateAcceptsOnlyTheVerifiedSameTickSearchParent() {
        Instant at = T0.minusSeconds(30);
        BusinessEvent shown = cardEvent("mbank_result_card_impression", 0, at);
        BusinessEvent click = cardEvent("mbank_result_card_click", 0, at);
        String nonce = "823f8767-9b70-4d1f-b85c-10eec3f5ded8";
        for (BusinessEvent row : List.of(shown, click)) {
            row.setSystemKey("mbank-demo");
            row.setProducer("mobile-ai-bank-agent");
            row.setSessionId("test-session");
            row.setSource("bound");
            row.setChannel("mobile");
            row.setCardType("WEALTH_PRODUCT");
            row.setCardId("card-" + nonce);
            row.setExposureId("exposure-" + nonce);
            row.setFlowId("flow-" + nonce);
        }
        // Exact SHA-256 of the test nonce, NUL, and the two action names.
        shown.setEventId("b8a4b439954d229f898a75a8781436eef46f1e6a98482e2b7bbbb8d72560a160");
        click.setEventId("aa8f4af4f6658071032a4c7540afb6e4135d581c154029c8d3b1f9986390305f");
        click.setActionType("primary_action");
        assertThat(lastValue("BUS-017", List.of(shown, click, click))).isEqualTo(1.0);
        for (BusinessEvent row : List.of(shown, click)) {
            row.setSystemKey("mobile-bank-jiuwen-java");
            row.setProducer("mobile-bank-jiuwen-java-workflow");
        }
        assertThat(lastValue("BUS-017", List.of(click, shown))).isEqualTo(1.0);
        click.setProducer("different-producer");
        assertThat(lastValue("BUS-017", List.of(shown, click))).isZero();
        click.setProducer(shown.getProducer());
        click.setSystemKey("mbank-demo");
        assertThat(lastValue("BUS-017", List.of(shown, click))).isZero();
        click.setSystemKey(shown.getSystemKey());
        click.setCreatedAt(at.minusMillis(1));
        assertThat(lastValue("BUS-017", List.of(shown, click))).isZero();
        click.setCreatedAt(at);
        shown.setEventId("wrong-parent-id");
        assertThat(lastValue("BUS-017", List.of(shown, click))).isZero();
    }

    @Test
    void searchResultClickRateIncludesClicksInThePartialFinalBucket() {
        Instant from = T0.minus(Duration.ofMinutes(7));
        List<BusinessEvent> events = List.of(
                cardEvent("mbank_result_card_impression", 0, from.plusSeconds(240)),
                cardEvent("mbank_result_card_click", 0, from.plusSeconds(360)));

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                queryWindow("BUS-017", "ai.agent.search.result.card.click.rate", from, T0),
                events, T0, Duration.ofMinutes(10));

        assertThat(result.points()).extracting(MetricPoint::value).containsExactly(0.0, 1.0);
        assertThat(result.points()).last().extracting(MetricPoint::timestamp).isEqualTo(T0);
    }

    @Test
    void searchResultClickRateDoesNotJoinAnExposureToAClickFromAnotherSystem() {
        String spring = "mbank-demo";
        String jiuwen = "mobile-bank-jiuwen-java";
        Instant from = T0.minus(Duration.ofMinutes(10));
        BusinessEvent impression = cardEvent("mbank_result_card_impression", 0, from.plusSeconds(240));
        impression.setSystemKey(spring);
        BusinessEvent click = cardEvent("mbank_result_card_click", 0, from.plusSeconds(360));
        click.setSystemKey(jiuwen);
        MetricQuery query = queryWindow("BUS-017", "ai.agent.search.result.card.click.rate", from, T0)
                .withGrantedSystemKeys(List.of(spring, jiuwen));

        var result = BusinessEventFunnelQuery.evaluate(query, List.of(impression, click), T0, Duration.ofMinutes(10));

        assertThat(result.sourceStates()).containsEntry(spring, MetricDataStatus.FRESH)
                .containsEntry(jiuwen, MetricDataStatus.NO_DATA);
        assertThat(result.points()).extracting(MetricPoint::systemKey).containsOnly(spring);
        assertThat(result.points()).extracting(MetricPoint::value).containsExactly(0.0, 0.0);
    }

    @Test
    void accountAndTransactionCardsCannotEnterBus017EvenWithCorrelationFields() {
        BusinessEvent account = cardEvent("mbank_result_card_impression", 0, T0.minusSeconds(40));
        account.setCardType("account");
        BusinessEvent transaction = cardEvent("mbank_result_card_impression", 1, T0.minusSeconds(30));
        transaction.setCardType("spec");
        BusinessEvent shownProduct = cardEvent("mbank_result_card_impression", 2, T0.minusSeconds(20));
        BusinessEvent clickedProduct = cardEvent("mbank_result_card_click", 2, T0.minusSeconds(10));
        assertThat(lastValue("BUS-017", List.of(account, transaction, shownProduct, clickedProduct)))
                .isEqualTo(1.0);
    }
    @Test
    void oneUnclickedSearchExposureIsZero() {
        assertThat(lastValue("BUS-017", List.of(
                cardEvent("mbank_result_card_impression", 0, T0.minusSeconds(30))))).isEqualTo(0.0);
    }

    @Test
    void turnOnlyCardEventDoesNotEnterTheCardFunnel() {
        BusinessEvent shown = event("mbank_result_card_impression", "user-bound", T0.minusSeconds(30));
        shown.setTurnId("turn-bound");

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("BUS-017", "ai.agent.result_card.click.rate"),
                List.of(shown),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void eligibleCardImpressionAndClickWithNoStartProduceZero() {
        List<BusinessEvent> cards = List.of(
                cardEvent("mbank_result_card_impression", 0, T0.minusSeconds(40)),
                cardEvent("mbank_result_card_click", 0, T0.minusSeconds(20)));

        assertThat(lastValue("BUS-009", cards)).isEqualTo(0.0);
        assertThat(lastValue("BUS-018", cards)).isEqualTo(0.0);

        MetricQueryResult success = BusinessEventFunnelQuery.evaluate(
                query("BUS-012", "ai.agent.funnel.conversion.rate"),
                cards, T0, Duration.ofMinutes(10));
        assertThat(success.points()).isEmpty();

        MetricQueryResult cancel = BusinessEventFunnelQuery.evaluate(
                query("USG-015", "ai.agent.session.cancel.rate"),
                cards, T0, Duration.ofMinutes(10));
        assertThat(cancel.points()).isEmpty();
    }

    @Test
    void businessStartUsersRequireAnEarlierEligibleClickAndDeduplicateWithinEachSystem() {
        for (String system : List.of("mobile-bank-jiuwen-java", "mbank-demo")) {
            String otherSystem = system.equals("mbank-demo") ? "mobile-bank-jiuwen-java" : "mbank-demo";
            BusinessEvent click = cardEvent("mbank_result_card_click", 0, T0.minusSeconds(360));
            BusinessEvent valid = flowEvent("mbank_business_flow_started", 0, T0.minusSeconds(120));
            BusinessEvent repeat = flowEvent("mbank_business_flow_started", 0, T0.minusSeconds(90));
            repeat.setFlowId("another-valid-flow");
            BusinessEvent orphan = flowEvent("mbank_business_flow_started", 1, T0.minusSeconds(90));
            BusinessEvent foreignClick = cardEvent("mbank_result_card_click", 1, T0.minusSeconds(360));
            for (BusinessEvent event : List.of(click, valid, repeat, orphan)) {
                event.setSystemKey(system);
            }
            foreignClick.setSystemKey(otherSystem);
            MetricQuery query = query("BUS-009", "ai.agent.business.process.start.user.count")
                    .withSystemKey(system).withGrantedSystemKeys(List.of(system, otherSystem));

            var result = BusinessEventFunnelQuery.evaluate(query,
                    List.of(click, valid, repeat, orphan, foreignClick), T0, Duration.ofMinutes(10));
            assertThat(result.points()).last().extracting(MetricPoint::value).isEqualTo(1.0);
            var missing = BusinessEventFunnelQuery.evaluate(query,
                    List.of(orphan, foreignClick), T0, Duration.ofMinutes(10));
            assertThat(missing.status()).isEqualTo(MetricDataStatus.NO_DATA);
        }
    }

    @Test
    void aKnownStartWithMissingUserIdentityDoesNotBecomeZero() {
        BusinessEvent click = cardEvent("mbank_result_card_click", 0, T0.minusSeconds(130));
        BusinessEvent started = flowEvent("mbank_business_flow_started", 0, T0.minusSeconds(100));
        started.setUserId(null);

        var result = BusinessEventFunnelQuery.evaluate(query("BUS-009", "ai.agent.business.process.start.user.count"),
                List.of(click, started), T0, Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void conversionCohortSurvivesFiveMinuteBoundary() {
        BusinessEvent click = cardEvent(
                "mbank_result_card_click", 1, T0.minus(Duration.ofMinutes(14)).minusSeconds(30));
        BusinessEvent started = flowEvent("mbank_business_flow_started", 1, T0.minus(Duration.ofMinutes(14)));
        BusinessEvent completed = flowEvent("mbank_business_flow_completed", 1, T0.minus(Duration.ofMinutes(2)));
        completed.setResult("ACCEPTED");

        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                queryWindow("BUS-012", "ai.agent.funnel.conversion.rate",
                        T0.minus(Duration.ofMinutes(15)), T0),
                List.of(click, started, completed),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.points()).isNotEmpty();
        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(1.0);
    }

    @Test
    void bus018AndBus012RejectUnattributedOrInvalidStartsJustLikeBus009() {
        BusinessEvent validClick = cardEvent("mbank_result_card_click", 0, T0.minusSeconds(180));
        BusinessEvent validStart = flowEvent("mbank_business_flow_started", 0, T0.minusSeconds(120));

        BusinessEvent orphanStart = flowEvent("mbank_business_flow_started", 1, T0.minusSeconds(100));
        BusinessEvent orphanComplete = flowEvent("mbank_business_flow_completed", 1, T0.minusSeconds(50));
        orphanComplete.setResult("SUCCESS");

        assertThat(BusinessEventFunnelQuery.evaluate(
                query("BUS-018", "ai.agent.business.guide.count"),
                List.of(orphanStart, orphanComplete), T0, Duration.ofMinutes(10)).status())
                .isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(BusinessEventFunnelQuery.evaluate(
                query("BUS-012", "ai.agent.funnel.conversion.rate"),
                List.of(orphanStart, orphanComplete), T0, Duration.ofMinutes(10)).status())
                .isEqualTo(MetricDataStatus.NO_DATA);

        // Mixed cohort: orphan start + completion must be excluded from both BUS-018 and BUS-012.
        List<BusinessEvent> mixed = List.of(validClick, validStart, orphanStart, orphanComplete);
        assertThat(lastValue("BUS-009", mixed)).isEqualTo(1.0);
        assertThat(lastValue("BUS-018", mixed)).isEqualTo(1.0);
        assertThat(lastValue("BUS-012", mixed)).isEqualTo(0.0);

        // Start preceding click must be rejected even with matching identifiers.
        BusinessEvent lateClick = cardEvent("mbank_result_card_click", 2, T0.minusSeconds(60));
        BusinessEvent earlyStart = flowEvent("mbank_business_flow_started", 2, T0.minusSeconds(120));
        BusinessEvent earlyComplete = flowEvent("mbank_business_flow_completed", 2, T0.minusSeconds(30));
        earlyComplete.setResult("ACCEPTED");
        assertThat(lastValue("BUS-018", List.of(lateClick, earlyStart, earlyComplete))).isEqualTo(0.0);
        assertThat(BusinessEventFunnelQuery.evaluate(
                query("BUS-012", "ai.agent.funnel.conversion.rate"),
                List.of(lateClick, earlyStart, earlyComplete), T0, Duration.ofMinutes(10)).status())
                .isEqualTo(MetricDataStatus.NO_DATA);

        // Start missing turnId, searchId, or cardId must be rejected.
        for (String missingField : List.of("turnId", "searchId", "cardId")) {
            BusinessEvent click = cardEvent("mbank_result_card_click", 3, T0.minusSeconds(180));
            BusinessEvent badStart = flowEvent("mbank_business_flow_started", 3, T0.minusSeconds(120));
            BusinessEvent badComplete = flowEvent("mbank_business_flow_completed", 3, T0.minusSeconds(60));
            badComplete.setResult("SUCCESS");
            switch (missingField) {
                case "turnId" -> badStart.setTurnId(null);
                case "searchId" -> badStart.setSearchId(" ");
                case "cardId" -> badStart.setCardId("");
            }
            assertThat(lastValue("BUS-018", List.of(click, badStart, badComplete))).isEqualTo(0.0);
            assertThat(BusinessEventFunnelQuery.evaluate(
                    query("BUS-012", "ai.agent.funnel.conversion.rate"),
                    List.of(click, badStart, badComplete), T0, Duration.ofMinutes(10)).status())
                    .isEqualTo(MetricDataStatus.NO_DATA);
        }

        // Cross-system click must not attribute a start even without explicit grantedSystemKeys.
        BusinessEvent foreignClick = cardEvent("mbank_result_card_click", 4, T0.minusSeconds(180));
        foreignClick.setSystemKey("mobile-bank-jiuwen-java");
        BusinessEvent localStart = flowEvent("mbank_business_flow_started", 4, T0.minusSeconds(120));
        localStart.setSystemKey("mbank-demo");
        BusinessEvent localComplete = flowEvent("mbank_business_flow_completed", 4, T0.minusSeconds(60));
        localComplete.setSystemKey("mbank-demo");
        localComplete.setResult("SUCCESS");
        assertThat(lastValue("BUS-018", List.of(foreignClick, localStart, localComplete))).isEqualTo(0.0);
        assertThat(BusinessEventFunnelQuery.evaluate(
                query("BUS-012", "ai.agent.funnel.conversion.rate"),
                List.of(foreignClick, localStart, localComplete), T0, Duration.ofMinutes(10)).status())
                .isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test
    void bus018ReturnsZeroWhenValidImpressionsHaveNoClicks() {
        BusinessEvent impression = cardEvent("mbank_result_card_impression", 0, T0.minusSeconds(40));
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query("BUS-018", "ai.agent.business.guide.count"),
                List.of(impression),
                T0,
                Duration.ofMinutes(10));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).isNotEmpty();
        assertThat(result.points().get(result.points().size() - 1).value()).isEqualTo(0.0);
    }

    @Test
    void bus018AndBus012RemainAvailableWhenAttributedFlowLacksUserId() {
        BusinessEvent click = cardEvent("mbank_result_card_click", 0, T0.minusSeconds(180));
        BusinessEvent started = flowEvent("mbank_business_flow_started", 0, T0.minusSeconds(120));
        started.setUserId(null);
        BusinessEvent completed = flowEvent("mbank_business_flow_completed", 0, T0.minusSeconds(60));
        completed.setUserId(null);
        completed.setResult("ACCEPTED");
        List<BusinessEvent> events = List.of(click, started, completed);

        assertThat(BusinessEventFunnelQuery.evaluate(
                query("BUS-009", "ai.agent.business.process.start.user.count"),
                events, T0, Duration.ofMinutes(10)).status())
                .isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(lastValue("BUS-018", events)).isEqualTo(1.0);
        assertThat(lastValue("BUS-012", events)).isEqualTo(1.0);
    }

    @Test
    void fallbackRateUsesLatestOutcomeAndControlledUserVisibleFailures() {
        List<BusinessEvent> events = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            BusinessEvent question = event("mbank_question_submit", "user-a", T0.minusSeconds(250 - index));
            question.setTurnId("q-" + index);
            events.add(question);
        }
        events.add(reasonedOutcome("q-0", "fallback", "DEPENDENCY_UNAVAILABLE", T0.minusSeconds(100)));
        events.add(reasonedOutcome("q-1", "fallback", "OUT_OF_SCOPE", T0.minusSeconds(90)));
        events.add(reasonedOutcome("q-2", "error", "UPSTREAM_ERROR", T0.minusSeconds(80)));
        events.add(reasonedOutcome("q-3", "fallback", "REROUTE_EXHAUSTED", T0.minusSeconds(70)));
        events.add(reasonedOutcome("q-4", "fallback", "UNABLE_TO_ANSWER", T0.minusSeconds(65)));
        events.add(reasonedOutcome("q-4", "completed", null, T0.minusSeconds(60)));
        // A valid business rule denial is not a model refusal or fallback.
        events.add(reasonedOutcome("q-5", "error", "BUSINESS_REJECTED", T0.minusSeconds(55)));

        assertThat(lastValue("QLT-027", events)).isEqualTo(0.4);
    }

    private static double lastValue(String metricId, List<BusinessEvent> events) {
        MetricQueryResult result = BusinessEventFunnelQuery.evaluate(
                query(metricId, "test." + metricId.toLowerCase()), events, T0, Duration.ofMinutes(10));
        assertThat(result.points()).isNotEmpty();
        return result.points().get(result.points().size() - 1).value();
    }

    private static BusinessEvent boundCard(String type, String cardId, Instant createdAt) {
        BusinessEvent event = event(type, "user-bound", createdAt);
        event.setTurnId("turn-bound");
        invokeSetter(event, "setCardId", cardId);
        return event;
    }

    private static BusinessEvent cardEvent(String type, int index, Instant createdAt) {
        BusinessEvent event = event(type, "user-" + index, createdAt.plusMillis(index));
        event.setTurnId("search-turn-1");
        event.setExposureId("exposure-" + index);
        event.setCardType("transfer");
        invokeSetter(event, "setSearchId", "search-1");
        invokeSetter(event, "setCardId", "card-" + index);
        return event;
    }

    private static BusinessEvent flowEvent(String type, int index, Instant createdAt) {
        BusinessEvent event = event(type, "user-" + index, createdAt.plusMillis(index));
        event.setTurnId("flow-turn-" + index);
        event.setSearchId("search-1");
        invokeSetter(event, "setFlowId", "flow-" + index);
        invokeSetter(event, "setCardId", "card-" + index);
        invokeSetter(event, "setBusinessType", index % 2 == 0 ? "TRANSFER" : "WEALTH_PURCHASE");
        return event;
    }

    private static BusinessEvent reasonedOutcome(
            String turnId, String result, String reason, Instant createdAt) {
        BusinessEvent event = outcome(turnId, result, createdAt);
        if (reason != null) {
            invokeSetter(event, "setOutcomeReason", reason);
        }
        return event;
    }

    private static void invokeSetter(BusinessEvent event, String method, String value) {
        try {
            BusinessEvent.class.getMethod(method, String.class).invoke(event, value);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("missing funnel field setter: " + method, exception);
        }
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

    private static MetricQuery queryWindow(
            String metricId, String canonicalName, Instant from, Instant to) {
        return new MetricQuery(metricId, canonicalName, from, to, "5m", java.util.Map.of());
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
