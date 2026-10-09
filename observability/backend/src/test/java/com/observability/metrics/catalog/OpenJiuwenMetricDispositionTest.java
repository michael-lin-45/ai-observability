package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OpenJiuwenMetricDispositionTest {

    private static final Path DISPOSITION = Path.of(
            "src/main/resources/semantic-mapping/openjiuwen-disposition-v1.json");

    @Test
    void allTwentyOneUpstreamMetricsHaveAnExplicitDispositionAndProfileExpectation() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode root = mapper.readTree(Files.readString(DISPOSITION));
        JsonNode metrics = root.path("metrics");

        assertThat(root.path("source_snapshot").path("repository").asText()).isEqualTo("jiuwenswarm");
        assertThat(root.path("source_snapshot").path("branch").asText()).isEqualTo("dev-stable");
        assertThat(root.path("source_snapshot").path("commit").asText())
                .isEqualTo("13178e69f4b97083c85a63a50bc00671e64329af");
        assertThat(metrics).hasSize(21);

        SemanticMappingProfile profile = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("openjiuwen-v1");
        Set<String> names = new HashSet<>();
        int mappedRows = 0;
        int mappingCases = 0;

        for (JsonNode metric : metrics) {
            String name = metric.path("name").asText();
            assertThat(name).isNotBlank();
            assertThat(names.add(name)).as("duplicate source metric %s", name).isTrue();
            assertThat(metric.path("kind").asText()).isNotBlank();
            assertThat(metric.path("unit").asText()).isNotBlank();
            assertThat(metric.path("disposition").asText()).isNotBlank();
            assertThat(metric.path("rationale").asText()).isNotBlank();

            JsonNode cases = metric.path("profile_expectations");
            assertThat(cases.isArray()).as("profile_expectations for %s", name).isTrue();
            if (!cases.isEmpty()) {
                mappedRows++;
            } else {
                assertThat(profile.resolve(name, Map.of()).mapped()).as(name).isFalse();
            }
            mappingCases += cases.size();

            for (JsonNode expected : cases) {
                Map<String, String> attributes = mapper.convertValue(
                        expected.path("attributes"),
                        new com.fasterxml.jackson.core.type.TypeReference<>() { });
                ResolvedMapping actual = profile.resolve(name, attributes);
                assertThat(actual.mapped()).as(name).isTrue();
                assertThat(actual.metricId()).as(name).isEqualTo(expected.path("metric_id").asText());
                assertThat(actual.fixedTags()).as(name).containsAllEntriesOf(
                        mapper.convertValue(expected.path("fixed_tags"),
                                new com.fasterxml.jackson.core.type.TypeReference<>() { }));
            }
        }

        assertThat(names).hasSize(21);
        assertThat(names).containsExactlyInAnyOrder(OpenJiuwenMetricReconciliationTest.E2E_METRICS);
        assertThat(mappedRows).as("profile candidates, not real-time ingestion acceptance").isEqualTo(7);
        assertThat(mappingCases).isEqualTo(8);
        assertThat(root.path("mapping_summary").path("realtime_eligible_rows").asInt()).isEqualTo(4);
        assertThat(root.path("mapping_summary").path("catalog_gated_profile_rows").asInt()).isEqualTo(3);
        assertThat(root.path("mapping_summary").path("source_metric_rows").asInt()).isEqualTo(21);
        assertThat(root.path("mapping_summary").path("profile_mapped_rows").asInt()).isEqualTo(mappedRows);
        assertThat(root.path("mapping_summary").path("profile_unmapped_rows").asInt())
                .isEqualTo(names.size() - mappedRows);
        assertThat(root.path("mapping_summary").path("profile_mapping_cases").asInt()).isEqualTo(mappingCases);
    }
}
