package com.observability.metrics.catalog;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricInstrument;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tests the real catalog boundary, not just successful profile ID lookup. */
class OpenJiuwenCatalogBoundaryTest {
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final SemanticMappingProfile profile = new SemanticMappingRepository(catalog).require("openjiuwen-v1");

    @Test
    void approvedToolCountDefinitionStillEnforcesCatalogAndProfileBoundaries() {
        var resolved = catalog.resolveForIngest("ai.agent.tool.execution.count", "AGT-020",
                MetricInstrument.COUNTER, "{call}", Map.of("tool_name", "query_balance"));
        assertThat(resolved.metricId()).isEqualTo("AGT-020");
        assertThat(profile.resolve("gen_ai.tool.call.count", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("gen_ai.tool.duration", Map.of()).mapped()).isFalse();
        assertThatThrownBy(() -> catalog.resolveForIngest("ai.agent.masking.success.rate", "GOV-006",
                MetricInstrument.COUNTER, "1", Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("external or evaluation source");
    }

    private BackendMetricCatalog.ResolvedMetric ingest(String name, MetricInstrument instrument, String unit,
                                                        Map<String, String> attributes) {
        ResolvedMapping mapped = profile.resolve(name, attributes);
        assertThat(mapped.mapped()).as(name).isTrue();
        Map<String, String> tags = new HashMap<>(attributes);
        tags.putAll(mapped.fixedTags());
        return catalog.resolveForIngest(mapped.renameCanonicalTo() == null ? name : mapped.renameCanonicalTo(),
                mapped.metricId(), instrument, unit, tags);
    }

    @Test
    void nativeRequestCountReachesTheRealCatalogWithoutBypassingNameOrUnitChecks() {
        var result = ingest("jiuwenclaw.request.count", MetricInstrument.COUNTER, "{request}", Map.of());
        assertThat(result.metricId()).isEqualTo("REL-016");
        assertThat(result.canonicalName()).isEqualTo("ai.agent.http.request.count");
        assertThat(result.unitScale()).isEqualTo(1);
    }

    @Test
    void skillProfileCandidatesRespectCatalogAndUnitContracts() {
        assertThat(profile.resolve("gen_ai.skill.call.count", Map.of()).renameCanonicalTo())
                .isEqualTo("ai.agent.skill.call.count");
        assertThat(profile.resolve("gen_ai.skill.error.count", Map.of()).renameCanonicalTo())
                .isEqualTo("ai.agent.skill.call.count");
        assertThat(profile.resolve("gen_ai.skill.duration", Map.of()).renameCanonicalTo())
                .isEqualTo("ai.agent.skill.duration");
        assertThat(ingest("gen_ai.skill.call.count", MetricInstrument.COUNTER, "{call}", Map.of()).metricId())
                .isEqualTo("AGT-016");
        assertThat(ingest("gen_ai.skill.duration", MetricInstrument.TIMER, "s", Map.of()).unitScale())
                .isEqualTo(1_000.0);
        assertThatThrownBy(() -> catalog.resolveForIngest("ai.agent.multimodal.token.usage", "RUN-021",
                MetricInstrument.COUNTER, "1", Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("external or evaluation source");
    }

    @Test
    void agentDurationRequiresItsOwnApprovedCatalogEntry() {
        String source = "bank.jiuwen.agent.execution.duration";
        assertThat(profile.resolve(source, Map.of()).mapped()).isFalse();

        // The historical D03 draft used AGT-021. An explicit tag cannot authorize that draft
        // or relabel an agent measurement as model latency or tool count.
        assertThatThrownBy(() -> ingest(source, MetricInstrument.TIMER, "ms", Map.of("ai.metric.id", "AGT-021")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown metric ID");
        for (String unrelated : java.util.List.of("RUN-005", "AGT-020")) {
            assertThatThrownBy(() -> ingest(source, MetricInstrument.TIMER, "ms", Map.of("ai.metric.id", unrelated)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("canonical name");
        }
    }

    @Test
    void requestErrorCountCannotClaimTheTurnDurationId() {
        assertThat(profile.resolve("jiuwenclaw.request.error.count", Map.of()).mapped()).isFalse();
        assertThatThrownBy(() -> catalog.resolveForIngest("ai.agent.turn.server.duration", "RUN-002",
                MetricInstrument.COUNTER, "{request}", Map.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyApprovedTokenTypesCanReachFixedCatalogTags() {
        assertThat(ingest("gen_ai.client.token.usage", MetricInstrument.COUNTER, "{token}",
                Map.of("gen_ai.token.type", "input")).metricId()).isEqualTo("RUN-011");
        assertThat(ingest("gen_ai.client.token.usage", MetricInstrument.COUNTER, "{token}",
                Map.of("gen_ai.token.type", "output")).metricId()).isEqualTo("RUN-012");
        for (String variant : new String[] { "cache_read", "cache_creation", "reasoning", "unknown" }) {
            assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", variant)).mapped())
                    .as(variant).isFalse();
        }
    }

    @Test
    void annotationConversionDoesNotWeakenNamesInstrumentsOrTokenAndTimeUnits() {
        for (String invalid : new String[] { "ms", "s", "{request}/s", "{}", "{request" }) {
            assertThatThrownBy(() -> ingest("jiuwenclaw.request.count", MetricInstrument.COUNTER, invalid, Map.of()))
                    .as(invalid).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> ingest("gen_ai.client.token.usage", MetricInstrument.COUNTER, "{request}",
                Map.of("gen_ai.token.type", "input"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ingest("gen_ai.skill.duration", MetricInstrument.TIMER, "{call}", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.resolveForIngest("jiuwenclaw.request.count", "REL-016",
                MetricInstrument.COUNTER, "1", Map.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
