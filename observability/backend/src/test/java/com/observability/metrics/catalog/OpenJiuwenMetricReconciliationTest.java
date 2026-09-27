package com.observability.metrics.catalog;

import com.observability.metrics.BackendMetricCatalog;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reconciles the 21 metric names listed by jiuwenswarm
 * {@code scripts/e2e_telemetry_trace.py} REQUIRED_METRICS against openjiuwen-v1.
 */
class OpenJiuwenMetricReconciliationTest {

    static final String[] E2E_METRICS = {
            "jiuwenclaw.request.duration",
            "jiuwenclaw.request.count",
            "jiuwenclaw.request.error.count",
            "jiuwenclaw.agent.duration",
            "gen_ai.client.operation.duration",
            "gen_ai.client.operation.count",
            "gen_ai.client.token.usage",
            "gen_ai.tool.duration",
            "gen_ai.tool.call.count",
            "gen_ai.tool.error.count",
            "jiuwenclaw.session.active",
            "jiuwenclaw.session.created.count",
            "jiuwenclaw.session.state",
            "jiuwenclaw.session.stuck",
            "jiuwenclaw.session.stuck_age_ms",
            "gen_ai.skill.call.count",
            "gen_ai.skill.duration",
            "gen_ai.skill.error.count",
            "gen_ai.tool.token.usage",
            "gen_ai.skill.token.usage",
            "gen_ai.client.token.first_token_duration",
    };

    @Test
    void twentyOneE2eMetricsMatchTheCurrentProfileWithoutTheForbiddenIds() throws Exception {
        assertThat(E2E_METRICS).hasSize(21);
        SemanticMappingProfile profile = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("openjiuwen-v1");

        assertThat(profile.resolve("jiuwenclaw.request.count", Map.of()).metricId()).isEqualTo("REL-016");
        assertThat(profile.resolve("jiuwenclaw.request.error.count", Map.of()).metricId()).isEqualTo("RUN-002");
        assertThat(profile.resolve("jiuwenclaw.request.error.count", Map.of()).fixedTags())
                .containsEntry("result", "error");
        assertThat(profile.resolve("jiuwenclaw.request.duration", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("jiuwenclaw.agent.duration", Map.of()).mapped()).isFalse();
        assertThat(profile.resolve("gen_ai.client.operation.duration", Map.of()).metricId()).isEqualTo("RUN-005");
        assertThat(profile.resolve("gen_ai.client.token.first_token_duration", Map.of()).metricId())
                .isEqualTo("RUN-004");
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", "input")).metricId())
                .isEqualTo("RUN-011");
        assertThat(profile.resolve("gen_ai.client.token.usage", Map.of("gen_ai.token.type", "cache_read")).metricId())
                .isEqualTo("RUN-011");
        assertThat(profile.resolve("gen_ai.skill.call.count", Map.of()).metricId()).isEqualTo("AGT-016");
        assertThat(profile.resolve("gen_ai.skill.error.count", Map.of()).metricId()).isEqualTo("AGT-016");
        assertThat(profile.resolve("gen_ai.skill.error.count", Map.of()).fixedTags())
                .containsEntry("result", "error");
        assertThat(profile.resolve("gen_ai.skill.token.usage", Map.of()).mapped()).isFalse();

        for (String gap : new String[] {
                "gen_ai.client.operation.count",
                "gen_ai.tool.duration",
                "gen_ai.tool.call.count",
                "gen_ai.tool.error.count",
                "gen_ai.tool.token.usage",
                "jiuwenclaw.session.active",
                "jiuwenclaw.session.created.count",
                "jiuwenclaw.session.state",
                "jiuwenclaw.session.stuck",
                "jiuwenclaw.session.stuck_age_ms",
        }) {
            assertThat(profile.resolve(gap, Map.of()).mapped())
                    .as(gap)
                    .isFalse();
        }

        String yaml = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/resources/semantic-mapping/openjiuwen-v1.yaml"));
        assertThat(yaml).doesNotContain("metric_id: REL-005");
        assertThat(yaml).doesNotContain("metric_id: REL-001");
        assertThat(yaml).doesNotContain("TBD__");
    }
}
