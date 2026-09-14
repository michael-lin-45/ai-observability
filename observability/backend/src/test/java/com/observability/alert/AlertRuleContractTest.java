package com.observability.alert;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.CatalogAlertThresholds;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQueryPort;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.MetricThresholdEvaluator;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AlertRuleContractTest {

    private static final Instant AT = Instant.parse("2026-08-25T08:00:00Z");

    @Test
    void modelErrorRateUsesModelCallCountAsItsDenominator() {
        AlertRuleDefinition rule = modelErrorRule(Duration.ZERO);

        assertThat(rule.formula()).isPresent();
        assertThat(rule.formula().orElseThrow().numeratorSignal())
                .isEqualTo("failed_model_calls");
        assertThat(rule.formula().orElseThrow().denominatorSignal())
                .isEqualTo("model_calls");
        assertThat(rule.formula().orElseThrow().denominatorSignal())
                .doesNotContain("session", "token", "http_request");
    }

    @Test
    void prometheusAndSqlAdaptersReachTheSameConclusionForTheSameFixture() {
        MetricQueryPort fixture = query -> new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(),
                List.of(new MetricPoint(AT, 0.25, 20.0, 5.0,
                        null, null, null, Map.of("model", "qwen"))),
                MetricDataStatus.FRESH, AT, 0, "fixture");
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        AlertRuleDefinition rule = modelErrorRule(Duration.ZERO);

        RuleEvaluationResult prometheus =
                new PrometheusRuleEvaluationAdapter(catalog, fixture).evaluate(rule, AT);
        RuleEvaluationResult sql =
                new SqlRuleEvaluationAdapter(catalog, fixture).evaluate(rule, AT);

        assertThat(prometheus.value()).isEqualTo(0.25);
        assertThat(sql.value()).isEqualTo(prometheus.value());
        assertThat(sql.status()).isEqualTo(prometheus.status());
        assertThat(sql.sampleSize()).isEqualTo(prometheus.sampleSize());
    }

    @Test
    void forDurationRejectsAOneSampleSpike() {
        AlertLifecycleStateMachine stateMachine = new AlertLifecycleStateMachine();
        AlertRuleDefinition rule = modelErrorRule(Duration.ofMinutes(1));
        RuleEvaluationResult breached = result(0.25);

        AlertLifecycleStateMachine.Transition first = stateMachine.decide(
                rule, breached, AlertLifecycleStateMachine.State.empty(), AT);
        AlertLifecycleStateMachine.Transition second = stateMachine.decide(
                rule, breached, first.state(), AT.plusSeconds(59));

        assertThat(first.action()).isEqualTo(AlertLifecycleStateMachine.Action.HOLD);
        assertThat(second.action()).isEqualTo(AlertLifecycleStateMachine.Action.HOLD);
        assertThat(second.state().firing()).isFalse();
    }

    @Test
    void firingAndRecoveryAreDeduplicatedByOneLifecycleFingerprint() {
        AlertLifecycleStateMachine stateMachine = new AlertLifecycleStateMachine();
        AlertRuleDefinition rule = modelErrorRule(Duration.ofMinutes(1));
        RuleEvaluationResult breached = result(0.25);

        AlertLifecycleStateMachine.Transition pending = stateMachine.decide(
                rule, breached, AlertLifecycleStateMachine.State.empty(), AT);
        AlertLifecycleStateMachine.Transition firing = stateMachine.decide(
                rule, breached, pending.state(), AT.plusSeconds(60));
        AlertLifecycleStateMachine.Transition duplicate = stateMachine.decide(
                rule, breached, firing.state(), AT.plusSeconds(90));
        AlertLifecycleStateMachine.Transition recovered = stateMachine.decide(
                rule, result(0.01), duplicate.state(), AT.plusSeconds(120));
        AlertLifecycleStateMachine.Transition repeatedRecovery = stateMachine.decide(
                rule, result(0.01), recovered.state(), AT.plusSeconds(150));

        assertThat(firing.action()).isEqualTo(AlertLifecycleStateMachine.Action.FIRE);
        assertThat(firing.fingerprint()).isNotBlank();
        assertThat(duplicate.action()).isEqualTo(AlertLifecycleStateMachine.Action.NONE);
        assertThat(duplicate.fingerprint()).isEqualTo(firing.fingerprint());
        assertThat(recovered.action()).isEqualTo(AlertLifecycleStateMachine.Action.RESOLVE);
        assertThat(recovered.fingerprint()).isEqualTo(firing.fingerprint());
        assertThat(repeatedRecovery.action()).isEqualTo(AlertLifecycleStateMachine.Action.NONE);
    }

    @Test
    void workbookSloRoundOneBindsAlertThresholdsAndLeavesObservationOnlyMetricsInactive() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricThresholdEvaluator evaluator = new MetricThresholdEvaluator();

        // RUN-003 is "越低越好" (HIGH_BAD): the workbook lands the P95 pair as the machine-readable
        // contract (warning 5000 ms, critical 10000 ms), breach on the upper side. The P50/P99 pairs
        // live in the「目标/阈值」note column only and do not feed target_status or the operator.
        CatalogAlertThresholds.Bound run003Warning =
                CatalogAlertThresholds.bind(catalog, evaluator, "RUN-003", "WARNING");
        assertThat(run003Warning.active()).isTrue();
        assertThat(run003Warning.threshold()).isEqualTo(5000d);
        assertThat(run003Warning.operator()).isEqualTo("GTE");
        CatalogAlertThresholds.Bound run003Critical =
                CatalogAlertThresholds.bind(catalog, evaluator, "RUN-003", "CRITICAL");
        assertThat(run003Critical.threshold()).isEqualTo(10000d);

        // AGT-002 is "越高越好" (LOW_BAD): the percent pair is scaled to 0.97 / 0.95, breach below.
        CatalogAlertThresholds.Bound agt002Warning =
                CatalogAlertThresholds.bind(catalog, evaluator, "AGT-002", "WARNING");
        assertThat(agt002Warning.active()).isTrue();
        assertThat(agt002Warning.threshold()).isEqualTo(0.97d);
        assertThat(agt002Warning.operator()).isEqualTo("LTE");

        // REL-016 is observation-only (request-spike rate). It has no expressible target, so the
        // engine must keep reporting SLO_INACTIVE instead of borrowing an unrelated bound.
        assertThat(CatalogAlertThresholds.bind(catalog, evaluator, "REL-016", "WARNING").active())
                .isFalse();

        // A metric with no workbook SLO pair stays inactive as well.
        assertThat(CatalogAlertThresholds.bind(catalog, evaluator, "BUS-009", "WARNING").active())
                .isFalse();
    }

    private AlertRuleDefinition modelErrorRule(Duration forDuration) {
        return new AlertRuleDefinition(
                "rule-model-errors", "REL-018", Map.of("model", "qwen"),
                AlertRuleDefinition.Aggregation.LAST_VALUE,
                AlertRuleDefinition.Comparator.GT,
                0.10, "5m", forDuration,
                AlertRuleDefinition.Severity.CRITICAL,
                Map.of("team", "ai-platform"), "bank-alert-platform",
                "AVAILABLE", true, "v1");
    }

    private RuleEvaluationResult result(double value) {
        return new RuleEvaluationResult(
                "REL-018", value, 20, MetricDataStatus.FRESH,
                AT.minusSeconds(300), AT, AT, "fixture");
    }
}
