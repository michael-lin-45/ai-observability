package com.observability.metrics.catalog;

import com.observability.metrics.BackendMetricCatalog;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 79 supplement §3.2 registration: the adapter-native LLM duration maps to RUN-005; the
 * tool count candidate uses approved AGT-020, whose source-readiness gate remains closed.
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
    void approvedToolCountCandidateMapsWithoutActivatingItsSource() {
        SemanticMappingProfile profile = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("openjiuwen-v1");

        var mapped = profile.resolve("bank.jiuwen.tool.execution.count", Map.of());
        assertThat(mapped.mapped()).isTrue();
        assertThat(mapped.metricId()).isEqualTo("AGT-020");
        assertThat(mapped.renameCanonicalTo()).isEqualTo("ai.agent.tool.execution.count");
        assertThat(new BackendMetricCatalog().describe("AGT-020").status())
                .isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
    }
}
