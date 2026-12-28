package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.model.SpanEntity;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AuxModelIoSummaryTest {
    @Test void explicitLlmKindRetainsUsageInGenerationSummary() {
        assertThat(TraceQueryService.classifySpanKind("example.model",
                Map.of("ai.span.kind", "LLM", "gen_ai.operation.name", "chat"))).isEqualTo("GEN_AI");
    }

    @Test void verifiedRerankingIsCountedOnlyOnceAndDoesNotMutateTrace() {
        var attrs = Map.of("rag.reranker", "model-v1", "rag.candidate_count", "8");
        var projected = AuxModelSummaryService.summaryAttributes("RAG:rerank", attrs, List.of(), Map.of());
        assertThat(projected).containsEntry("ai.aux.kind", "RERANK").containsEntry("ai.aux.model", "model-v1");
        assertThat(attrs).doesNotContainKey("ai.aux.kind");
        assertThat(AuxModelSummaryService.summaryAttributes("RAG:retrieve", attrs, List.of(), Map.of())).isSameAs(attrs);
        var child = new com.observability.model.SpanEntity();
        child.setSpanId("rank");
        assertThat(AuxModelSummaryService.summaryAttributes("RAG:rerank", attrs, List.of(child),
                Map.of("rank", Map.of("ai.aux.kind", "RERANK")))).isSameAs(attrs);
    }

    @Test
    void exposesOnlySupportedVersionedAuxiliarySummaries() {
        var rec = Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.io.schema", "summary.v1");
        var embed = Map.of("ai.aux.kind", "EMBEDDING", "ai.aux.io.schema", "summary.v1");
        String safe = "{\"selectedCount\":1,\"selectedIds\":[\"sku-426551\"]}";
        assertThat(AuxModelIoSummary.validate(rec, "ai.io.response", safe)).isEqualTo(safe);
        assertThat(AuxModelIoSummary.validate(rec, "ai.io.prompt", safe)).isNull();
        assertThat(AuxModelIoSummary.validate(Map.of("ai.aux.kind", "RECOMMENDATION"), "ai.io.response", safe)).isNull();
        assertThat(AuxModelIoSummary.validate(rec, "ai.io.response", "{\"selectedIds\":[\"13800138000\"]}")).isNull();
        assertThat(AuxModelIoSummary.validate(rec, "ai.io.response", "{\"password\":\"fixture\"}")).isNull();
        assertThat(AuxModelIoSummary.validate(embed, "ai.io.response", "{\"dimensions\":[1536]}")).isNotNull();
        assertThat(AuxModelIoSummary.validate(embed, "ai.io.response", "{\"vectors\":[[0.123]]}")).isNull();
    }
    @Test
    void filtersAuxiliaryIoAtFirstWriteAndKeepsSafeSummary() throws Exception {
        var parser = new OtlpParserService(mock(RedisMetricsService.class), mock(MetricsAggRepository.class),
                mock(SpanRepository.class), mock(LogRepository.class), new ObjectMapper(), mock(MetricIngestPort.class),
                new BackendMetricCatalog(), mock(MetricCompatibilityGuard.class), false);
        var project = OtlpParserService.class.getDeclaredMethod("buildAttributesJson", List.class, List.class, SpanEntity.class);
        project.setAccessible(true);
        var rejected = new SpanEntity();
        var kind = attribute("ai.aux.kind", "RECOMMENDATION");
        var raw = attribute("ai.io.prompt", "unstructured sensitive context");
        project.invoke(parser, List.of(kind, raw), List.of(), rejected);
        assertThat(rejected.getIoPromptMasked()).isNull();
        var accepted = new SpanEntity();
        String encoded = new ObjectMapper().createObjectNode().put("candidateCount", 4).toString();
        var summary = attribute("ai.io.prompt", encoded);
        project.invoke(parser, List.of(kind, attribute(AuxModelIoSummary.SCHEMA_KEY, "summary.v1"), summary),
                List.of(), accepted);
        assertThat(accepted.getIoPromptMasked()).isEqualTo(encoded);
    }

    private static OtlpMetricPayload.Attribute attribute(String key, String text) {
        var attribute = new OtlpMetricPayload.Attribute();
        attribute.setKey(key);
        var value = new OtlpMetricPayload.Value();
        value.setStringValue(text);
        attribute.setValue(value);
        return attribute;
    }

}
