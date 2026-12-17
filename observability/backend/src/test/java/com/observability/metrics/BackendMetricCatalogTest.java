package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BackendMetricCatalogTest {

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Test
    void ingestUsesCatalogIdentityInstrumentUnitAndAllowedTags() {
        BackendMetricCatalog.ResolvedMetric resolved = catalog.resolveForIngest(
                "gen_ai.client.operation.duration",
                "RUN-005",
                MetricInstrument.TIMER,
                "s",
                Map.of(
                        "gen_ai.request.model", "bank-model-v1",
                        "session.id", "sensitive",
                        "unbounded.attribute", "drop-me"));

        assertThat(resolved.metricId()).isEqualTo("RUN-005");
        assertThat(resolved.canonicalName()).isEqualTo("gen_ai.client.operation.duration");
        assertThat(resolved.unitScale()).isEqualTo(1_000.0);
        assertThat(resolved.tags()).containsOnly(Map.entry("model", "bank-model-v1"));
    }

    @Test
    void durationUnitAliasesPreserveRealMillisecondValues() {
        BackendMetricCatalog.ResolvedMetric abbreviated = catalog.resolveForIngest(
                "ai.agent.turn.server.duration",
                "RUN-002",
                MetricInstrument.TIMER,
                "ms",
                Map.of("result", "completed"));
        BackendMetricCatalog.ResolvedMetric micrometer = catalog.resolveForIngest(
                "ai.agent.turn.server.duration",
                "RUN-002",
                MetricInstrument.TIMER,
                "milliseconds",
                Map.of("result", "completed"));
        BackendMetricCatalog.ResolvedMetric seconds = catalog.resolveForIngest(
                "ai.agent.turn.server.duration",
                "RUN-002",
                MetricInstrument.TIMER,
                "seconds",
                Map.of("result", "completed"));

        assertThat(abbreviated.unitScale()).isEqualTo(1.0);
        assertThat(micrometer.unitScale()).isEqualTo(1.0);
        assertThat(seconds.unitScale()).isEqualTo(1_000.0);
    }

    @Test
    void unknownOrMismatchedIdentityIsRejected() {
        assertThatThrownBy(() -> catalog.resolveForIngest(
                "gen_ai.client.operation.duration", "RUN-999", MetricInstrument.TIMER, "s", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.resolveForIngest(
                "wrong.name", "RUN-005", MetricInstrument.TIMER, "s", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.resolveForIngest(
                "gen_ai.client.operation.duration", "RUN-005", MetricInstrument.COUNTER, "1", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void externallyEvaluatedMetricCannotBeIngestedAsFreshOtlpTelemetry() {
        assertThat(catalog.governsCanonicalName(
                "ai.agent.incident.recovery.duration")).isTrue();
        assertThat(catalog.governsCanonicalName("legacy.request.count")).isFalse();

        assertThatThrownBy(() -> catalog.resolveForIngest(
                "ai.agent.incident.recovery.duration",
                "REL-011",
                MetricInstrument.TIMER,
                "ms",
                Map.of("service", "mobile-agent")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("external or evaluation source");
    }

    @Test
    void queryIsCatalogDrivenAndBounded() {
        Instant to = Instant.parse("2026-08-25T10:00:00Z");
        MetricQuery query = catalog.governQuery(
                "RUN-005", null, to.minusSeconds(3_600), to, "5m",
                Map.of("model", "bank-model-v1"));

        assertThat(query.canonicalName()).isEqualTo("gen_ai.client.operation.duration");

        assertThatThrownBy(() -> catalog.governQuery(
                "RUN-005", null, to.minus(Duration.ofDays(90).plusSeconds(1)), to, "5m", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.governQuery(
                "RUN-005", null, to.minusSeconds(300), to, "5m",
                Map.of("session.id", "forbidden")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
