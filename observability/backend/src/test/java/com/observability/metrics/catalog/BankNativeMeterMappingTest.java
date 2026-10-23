package com.observability.metrics.catalog;

import com.observability.metrics.BackendMetricCatalog;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 79 supplement §3.2 registration: the adapter-native LLM duration maps to RUN-005; the
 * tool execution count has no governed catalog id yet (SC-06) and must stay unmapped
 * instead of borrowing a placeholder.
 */
class BankNativeMeterMappingTest {

    @Test
    void nativeLlmDurationMapsToRun005WithGoverningCatalogRow() {
        SemanticMappingProfile profile = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("openjiuwen-v1");

        ResolvedMapping mapped = profile.resolve("bank.jiuwen.llm.execution.duration", Map.of());
        assertThat(mapped.mapped()).isTrue();
        assertThat(mapped.metricId()).isEqualTo("RUN-005");
        var descriptor = new BackendMetricCatalog().describe("RUN-005");
        assertThat(descriptor).isNotNull();
        assertThat(descriptor.unit()).isEqualToIgnoringCase("ms");

        ResolvedMapping legacy = profile.resolve("gen_ai.client.operation.duration", Map.of());
        assertThat(legacy.mapped()).isTrue();
        assertThat(legacy.metricId()).isEqualTo("RUN-005");
    }

    @Test
    void toolExecutionCountStaysUnmappedUntilTheCatalogGateCloses() {
        SemanticMappingProfile profile = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("openjiuwen-v1");

        assertThat(profile.resolve("bank.jiuwen.tool.execution.count", Map.of()).mapped()).isFalse();
    }
}
