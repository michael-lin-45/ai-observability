package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RUN-016 / AGT-002 持久化闭合轮次口径（TRN-BE-01 ~ TRN-BE-03）。
 *
 * <p>判据不是"有没有出数"，而是分母是否严格排除 {@code NOT_ENTERED}、重试恢复是否不误报超限、
 * 跨桶轮次是否按受理时刻归桶、重放是否幂等。</p>
 */
class SettledTurnCohortQueryTest {

    private static final Instant FROM = Instant.parse("2026-12-12T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-12T10:05:00Z");
    private static final String SYSTEM = "mbank-demo";
    private static final String PRODUCER = "mobile-ai-bank-agent";

    private final List<SettledTurnCohortQuery.ClosedTurn> store = new ArrayList<>();
    private final SettledTurnCohortQuery query = new SettledTurnCohortQuery((systems, from, to) -> store);

    @Test
    void excludesPreInferenceShortCircuitFromTheContextLimitDenominator() {
        // TRN-BE-01：A(NOT_ENTERED+SUCCESS)、B(ENTERED+SUCCESS)、C(CONTEXT_LIMIT_FAILURE+FAILURE)。
        store.add(turn("A", Instant.parse("2026-12-12T10:01:00Z"), "SUCCESS", "NOT_ENTERED"));
        store.add(turn("B", Instant.parse("2026-12-12T10:02:00Z"), "SUCCESS", "ENTERED"));
        store.add(turn("C", Instant.parse("2026-12-12T10:03:00Z"), "FAILURE", "CONTEXT_LIMIT_FAILURE"));

        MetricQueryResult contextLimit = query.query(metric("RUN-016", FROM, TO, "5m"));

        assertThat(contextLimit.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(contextLimit.source()).isEqualTo("settled-turn-push-v1");
        assertThat(contextLimit.points()).hasSize(1);
        assertThat(contextLimit.points().get(0).value()).isEqualTo(0.5);
        assertThat(contextLimit.points().get(0).count()).isEqualTo(2.0);
        assertThat(contextLimit.points().get(0).sum()).isEqualTo(1.0);

        MetricQueryResult agentSuccess = query.query(metric("AGT-002", FROM, TO, "5m"));

        assertThat(agentSuccess.points()).hasSize(1);
        assertThat(agentSuccess.points().get(0).value()).isEqualTo(2.0 / 3.0);
        assertThat(agentSuccess.points().get(0).count()).isEqualTo(3.0);
    }

    @Test
    void retriedRecoveryAndPlainHttpFailuresNeverReportContextLimitFailures() {
        // TRN-BE-02：超限后裁剪重试恢复 => 归一为 ENTERED + SUCCESS；普通 400 / max_tokens 截断 => FAILURE。
        store.add(turn("recovered", Instant.parse("2026-12-12T10:01:00Z"), "SUCCESS", "ENTERED"));
        store.add(turn("http400", Instant.parse("2026-12-12T10:02:00Z"), "FAILURE", "ENTERED"));

        MetricQueryResult result = query.query(metric("RUN-016", FROM, TO, "5m"));

        assertThat(result.points()).hasSize(1);
        assertThat(result.points().get(0).value()).isZero();
        assertThat(result.points().get(0).count()).isEqualTo(2.0);
        assertThat(result.points().get(0).sum()).isZero();
    }

    @Test
    void bucketsByAdmissionInstantAndKeepsCancelledTurnsInTheAgentDenominator() {
        // TRN-BE-03：10:04:50 受理、10:06:10 结算的慢轮次仍归入 (10:00,10:05]。
        store.add(new SettledTurnCohortQuery.ClosedTurn(SYSTEM, PRODUCER,
                Instant.parse("2026-12-12T10:04:50Z"), "SUCCESS", "ENTERED",
                Instant.parse("2026-12-12T10:06:10Z")));
        // 无前置 question_submit 的 CANCELLED 轮次也必须计入 AGT-002 分母。
        store.add(new SettledTurnCohortQuery.ClosedTurn(SYSTEM, PRODUCER,
                Instant.parse("2026-12-12T10:02:00Z"), "CANCELLED", "NOT_ENTERED",
                Instant.parse("2026-12-12T10:02:30Z")));

        MetricQueryResult agentSuccess = query.query(metric("AGT-002", FROM, TO, "5m"));

        assertThat(agentSuccess.points()).hasSize(1);
        assertThat(agentSuccess.points().get(0).timestamp()).isEqualTo(TO);
        assertThat(agentSuccess.points().get(0).count()).isEqualTo(2.0);
        assertThat(agentSuccess.points().get(0).value()).isEqualTo(0.5);
    }

    @Test
    void ignoresReplayedDuplicatesThroughTheDeterministicIdempotencyKey() {
        // 同一 (systemKey, producer, turnId) 的重放由确定性 event_id 幂等，端口只看见一条事实。
        var duplicated = turn("dup", Instant.parse("2026-12-12T10:01:00Z"), "SUCCESS", "ENTERED");
        store.add(duplicated);

        MetricQueryResult result = query.query(metric("AGT-002", FROM, TO, "5m"));

        assertThat(result.points()).hasSize(1);
        assertThat(result.points().get(0).count()).isEqualTo(1.0);
    }

    @Test
    void returnsNoDataInsteadOfWaitingForABankProcess() {
        MetricQueryResult result = query.query(metric("RUN-016", FROM, TO, "5m"));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void servesLongerGovernedWindowsAndProducerTags() {
        store.add(turn("long", Instant.parse("2026-12-12T09:30:00Z"), "SUCCESS", "ENTERED"));

        MetricQueryResult hourly = query.query(metric("AGT-002",
                Instant.parse("2026-12-12T09:00:00Z"), Instant.parse("2026-12-12T10:00:00Z"), "5m"));
        assertThat(hourly.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(hourly.points().get(0).tags()).containsEntry("producer_id", PRODUCER);

        MetricQueryResult filtered = query.query(new MetricQuery("AGT-002", "ai.agent.execution.success.rate",
                Instant.parse("2026-12-12T09:00:00Z"), Instant.parse("2026-12-12T10:00:00Z"), "5m",
                Map.of("producer_id", "someone-else"), SYSTEM, List.of(SYSTEM)));
        assertThat(filtered.status()).isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test
    void reportsAllSystemScopeWhenTheQueryIsNotNarrowed() {
        store.add(turn("s1", Instant.parse("2026-12-12T10:01:00Z"), "SUCCESS", "ENTERED"));

        MetricQueryResult result = query.query(new MetricQuery("AGT-002", "ai.agent.execution.success.rate",
                FROM, TO, "5m", Map.of(), null, List.of(SYSTEM, "mobile-bank-jiuwen-java")));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).hasSize(1);
        assertThat(result.points().get(0).systemKey()).isEqualTo(SYSTEM);
    }

    private static SettledTurnCohortQuery.ClosedTurn turn(String id, Instant admittedAt,
                                                          String outcome, String inference) {
        return new SettledTurnCohortQuery.ClosedTurn(SYSTEM, PRODUCER, admittedAt, outcome, inference,
                admittedAt.plusSeconds(30));
    }

    private static MetricQuery metric(String id, Instant from, Instant to, String window) {
        return new MetricQuery(id, id, from, to, window, Map.of(), SYSTEM, List.of(SYSTEM));
    }
}
