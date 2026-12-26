package com.observability.metrics.catalog;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.LlmLifecycleProjection;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RawLlmLifecycleMappingTest {

    @Test
    void legacyProfileMapsExactLifecycleCountersToPrivateOperandsOnly() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SemanticMappingProfile profile = new SemanticMappingRepository(catalog)
                .require(SemanticMappingRepository.LEGACY_PROFILE);

        assertThat(profile.resolve("llm.call.started", Map.of()).metricId())
                .isEqualTo("__raw_llm_call_started");
        assertThat(profile.resolve("llm.call.failed", Map.of()).metricId())
                .isEqualTo("__raw_llm_call_failed");
        assertThat(profile.resolve("llm.call.started", Map.of("ai.metric.id", "REL-016")).metricId())
                .isEqualTo("__raw_llm_call_started");
        assertThat(catalog.listCatalog()).extracting(BackendMetricCatalog.MetricCatalogEntry::metricId)
                .doesNotContain("__raw_llm_call_started", "__raw_llm_call_failed");
        assertThatThrownBy(() -> catalog.describe("__raw_llm_call_started"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void jiuwenUsesExactLifecycleCountersBeforeGenericMetricLabels() {
        var profile = new SemanticMappingRepository(new BackendMetricCatalog()).require("openjiuwen-v1");
        for (String name : java.util.List.of("llm.call.started", "llm.call.failed")) {
            assertThat(profile.resolve(name, Map.of("ai.metric.id", "REL-016")).metricId())
                    .isEqualTo(LlmLifecycleProjection.metricIdFor(name));
        }
    }

    @Test
    void privateOperandTagProjectionDropsUnboundedAndUnrecognizedDimensions() {
        assertThat(LlmLifecycleProjection.isInternalMetricId(null)).isFalse();
        assertThat(LlmLifecycleProjection.projectTags(LlmLifecycleProjection.RAW_CALL_FAILED_NAME,
                Map.of("model", "gpt-test", "error_type", "TimeoutException",
                        "user.email", "private@example.test", "request.id", "request-123")))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "model", "gpt-test", "error_type", "TimeoutException"));
        assertThat(LlmLifecycleProjection.projectTags(LlmLifecycleProjection.RAW_CALL_STARTED_NAME,
                Map.of("model", "bad value with spaces", "error_type", "TimeoutException")))
                .isEmpty();
    }
}
