package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DerivedMetricEvaluatorTest {

    private static final Instant AT = Instant.parse("2026-08-30T12:00:00Z");
    private final DerivedMetricEvaluator evaluator = new DerivedMetricEvaluator();

    @Test
    void ratioAndComplementRejectInvalidDenominatorsAndPreserveFractions() {
        assertThat(evaluator.ratio(8, 10, 1)).hasValue(0.8);
        assertThat(evaluator.ratio(0, 0, 1)).isEmpty();
        assertThat(evaluator.ratio(8, 10, 11)).isEmpty();
        assertThat(evaluator.complement(0.8).orElseThrow()).isCloseTo(0.2, within(1.0e-12));
        assertThat(evaluator.complement(1.2)).isEmpty();
    }

    @Test
    void complementBuildsOneFreshDerivedPoint() {
        MetricQuery target = query("GOV-002", "ai.agent.security.policy.correct.block.rate");
        MetricQuery sourceQuery = query("GOV-004", "ai.agent.security.policy.block.miss.rate");
        MetricQueryResult source = fresh(sourceQuery, 0.12, 40);

        MetricQueryResult result = evaluator.evaluate(
                DerivedMetricEvaluator.Formula.ONE_MINUS_RATIO,
                target,
                List.of(source),
                null);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(0.88);
        assertThat(result.source()).isEqualTo("derived:GOV-004");
    }

    @Test
    void waitingEvaluationAndMinimumSampleAreNotTurnedIntoValues() {
        MetricQuery target = query("GOV-002", "ai.agent.security.policy.correct.block.rate");
        MetricQuery sourceQuery = query("GOV-004", "ai.agent.security.policy.block.miss.rate");

        MetricQueryResult waiting = evaluator.evaluate(
                DerivedMetricEvaluator.Formula.ONE_MINUS_RATIO,
                target,
                List.of(MetricQueryResult.waitingEvaluation(sourceQuery, "catalog")),
                null);
        MetricQueryResult undersampled = evaluator.evaluate(
                DerivedMetricEvaluator.Formula.ONE_MINUS_RATIO,
                target,
                List.of(fresh(sourceQuery, 0.12, 4)),
                5);

        assertThat(waiting.status()).isEqualTo(MetricDataStatus.WAITING_EVALUATION);
        assertThat(undersampled.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(waiting.points()).isEmpty();
        assertThat(undersampled.points()).isEmpty();
    }

    private static MetricQuery query(String id, String canonicalName) {
        return new MetricQuery(id, canonicalName, AT.minusSeconds(300), AT, "5m", Map.of());
    }

    private static MetricQueryResult fresh(MetricQuery query, double value, double count) {
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(),
                List.of(new MetricPoint(AT, value, count, value * count,
                        null, null, null, Map.of())),
                MetricDataStatus.FRESH, AT, 0, "evaluation");
    }

    private static org.assertj.core.data.Offset<Double> within(double value) {
        return org.assertj.core.data.Offset.offset(value);
    }
}
