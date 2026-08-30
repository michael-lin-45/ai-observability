package com.observability.metrics;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MetricThresholdEvaluatorTest {

    private final MetricThresholdEvaluator evaluator = new MetricThresholdEvaluator();

    @Test
    void highBadThresholdEscalatesFromOkToWarnToRisk() {
        MetricThresholdEvaluator.Target target = MetricThresholdEvaluator.Target.activeHighBad(80, 90);

        assertThat(evaluator.evaluate(target, 79)).isEqualTo(MetricThresholdStatus.OK);
        assertThat(evaluator.evaluate(target, 80)).isEqualTo(MetricThresholdStatus.WARN);
        assertThat(evaluator.evaluate(target, 90)).isEqualTo(MetricThresholdStatus.RISK);
    }

    @Test
    void lowBadThresholdEscalatesInTheOppositeDirection() {
        MetricThresholdEvaluator.Target target = MetricThresholdEvaluator.Target.activeLowBad(0.95, 0.90);

        assertThat(evaluator.evaluate(target, 0.96)).isEqualTo(MetricThresholdStatus.OK);
        assertThat(evaluator.evaluate(target, 0.92)).isEqualTo(MetricThresholdStatus.WARN);
        assertThat(evaluator.evaluate(target, 0.89)).isEqualTo(MetricThresholdStatus.RISK);
    }

    @Test
    void inactiveIncompleteAndNonFiniteTargetsStayUnknown() {
        assertThat(evaluator.evaluate(MetricThresholdEvaluator.Target.inactive(), 123))
                .isEqualTo(MetricThresholdStatus.UNKNOWN);
        assertThat(evaluator.evaluate(
                new MetricThresholdEvaluator.Target(
                        true, MetricThresholdEvaluator.Direction.HIGH_BAD, 80.0, null, true),
                90))
                .isEqualTo(MetricThresholdStatus.UNKNOWN);
        assertThat(evaluator.evaluate(MetricThresholdEvaluator.Target.activeHighBad(80, 90), Double.NaN))
                .isEqualTo(MetricThresholdStatus.UNKNOWN);
    }
}
