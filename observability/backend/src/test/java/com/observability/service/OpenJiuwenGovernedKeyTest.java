package com.observability.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.model.SpanEntity;
import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OpenJiuwenGovernedKeyTest {

    private static final List<String> TOOL_CONTENT_ALIASES = List.of(
            "gen_ai.tool.input",
            "gen_ai.tool.output",
            "gen_ai.tool.call.arguments",
            "gen_ai.tool.call.result",
            "gen_ai.tool.arguments",
            "gen_ai.tool.result");

    private static final String PII = "phone=13812345678 id=11010519900101123X "
            + "card=6222021234561234 secret=sk-live-secret-key";

    @Test
    void openJiuwenProfileClassifiesEverySourceKeyAndRequiredSensitiveExceptions() {
        var groups = new SemanticMappingRepository(new BackendMetricCatalog())
                .require("openjiuwen-v1")
                .governedKeyGroups();

        assertThat(groups.inventory()).hasSize(62);
        assertThat(groups.mask()).containsExactlyInAnyOrder(
                "openjiuwen.agent.inputs",
                "openjiuwen.agent.outputs",
                "openjiuwen.http.request_body",
                "openjiuwen.http.response_summary",
                "openjiuwen.subagent.query",
                "openjiuwen.subagent.content_summary",
                "openjiuwen.va.query_description",
                "openjiuwen.va.query_intent",
                "openjiuwen.va.response_summary",
                "openjiuwen.llm.reasoning_content");
        assertThat(groups.drop()).containsExactlyInAnyOrder(
                "openjiuwen.stream.text",
                "openjiuwen.stream.tool_call.arguments_delta",
                "openjiuwen.gen_ai.response.prompt_token_ids",
                "openjiuwen.gen_ai.response.completion_token_ids",
                "openjiuwen.gen_ai.response.logprobs",
                "openjiuwen.trajectory.payload",
                "openjiuwen.subagent.sub_agent_url");
        assertThat(groups.retain()).hasSize(56);
        assertThat(groups.mask()).doesNotContainAnyElementsOf(groups.drop());
        assertThat(groups.mask()).doesNotContainAnyElementsOf(groups.retain());
        assertThat(groups.drop()).doesNotContainAnyElementsOf(groups.retain());
    }

    @Test
    void startupRejectsAnOpenJiuwenInventoryKeyWithoutExactlyOneGovernanceGroup() throws IOException {
        String yaml;
        try (var input = getClass().getResourceAsStream("/semantic-mapping/openjiuwen-v1.yaml")) {
            if (input == null) {
                throw new IllegalStateException("openjiuwen-v1.yaml is missing from the test classpath");
            }
            yaml = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
        }
        int retainStart = yaml.indexOf("  retain:\n", yaml.indexOf("governed_key_groups:"));
        assertThat(retainStart).isGreaterThanOrEqualTo(0);
        int inventoryKey = yaml.indexOf("    - openjiuwen.trace.root\n", retainStart);
        assertThat(inventoryKey).isGreaterThanOrEqualTo(0);
        String invalid = yaml.substring(0, inventoryKey)
                + yaml.substring(inventoryKey + "    - openjiuwen.trace.root\n".length());

        assertThatThrownBy(() -> SemanticMappingRepository.fromYaml(invalid, new BackendMetricCatalog()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("openjiuwen-v1")
                .hasMessageContaining("governed_key_groups");
    }

    @Test
    void everyToolContentAliasMasksAllFourPiiKindsBeforeSpanPersistence() throws Exception {
        Harness harness = newHarness();
        SpanRepository spans = harness.spans();
        org.mockito.ArgumentCaptor<SpanEntity> saved = org.mockito.ArgumentCaptor.forClass(SpanEntity.class);
        when(spans.save(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));

        OtlpTracePayload payload = traceWithAttributes(TOOL_CONTENT_ALIASES.stream()
                .map(key -> stringAttribute(key, PII))
                .toList());
        assertThat(harness.parser().parseTraces(payload)).isEqualTo(1);

        JsonNode attributes = new ObjectMapper().readTree(saved.getValue().getAttributes());
        for (String alias : TOOL_CONTENT_ALIASES) {
            String masked = attributes.path(alias).asText();
            assertThat(masked)
                    .as("masked value for alias %s", alias)
                    .contains("138****5678", "110***********123X", "6222 **** **** 1234", "[REDACTED_KEY]")
                    .doesNotContain("13812345678", "11010519900101123X", "6222021234561234", "sk-live-secret-key");
        }
    }

    @Test
    void droppedAndUnknownOpenJiuwenKeysAreOmittedAndRecordedWithoutValues() throws Exception {
        Harness harness = newHarness();
        SpanRepository spans = harness.spans();
        org.mockito.ArgumentCaptor<SpanEntity> saved = org.mockito.ArgumentCaptor.forClass(SpanEntity.class);
        when(spans.save(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));

        OtlpTracePayload payload = traceWithAttributes(List.of(
                stringAttribute("openjiuwen.subagent.sub_agent_url", "http://10.0.0.2/internal-agent?token=secret"),
                stringAttribute("openjiuwen.future.customer_payload", "phone=13812345678"),
                stringAttribute("openjiuwen.trace.root", "root-1")));
        assertThat(harness.parser().parseTraces(payload)).isEqualTo(1);

        JsonNode attributes = new ObjectMapper().readTree(saved.getValue().getAttributes());
        assertThat(attributes.has("openjiuwen.subagent.sub_agent_url")).isFalse();
        assertThat(attributes.has("openjiuwen.future.customer_payload")).isFalse();
        assertThat(attributes.path("openjiuwen.trace.root").asText()).isEqualTo("root-1");
        assertThat(harness.ledger().pendingCount(
                "jiuwen", "openjiuwen.subagent.sub_agent_url", "DROPPED_KEY")).isEqualTo(1);
        assertThat(harness.ledger().pendingCount(
                "jiuwen", "openjiuwen.future.customer_payload", "UNCLASSIFIED_KEY")).isEqualTo(1);
    }

    @Test
    void logAttributesUseTheSameFailClosedGovernanceAsSpans() throws Exception {
        Harness harness = newHarness();
        org.mockito.ArgumentCaptor<LogEntity> saved = org.mockito.ArgumentCaptor.forClass(LogEntity.class);
        when(harness.logs().save(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));
        OtlpLogPayload payload = logWithAttributes(List.of(
                stringAttribute("openjiuwen.subagent.sub_agent_url", "http://10.0.0.2/internal-agent"),
                stringAttribute("openjiuwen.future.customer_payload", "phone=13812345678"),
                stringAttribute("gen_ai.tool.result", PII)));

        assertThat(harness.parser().parseLogs(payload)).isEqualTo(1);

        JsonNode attributes = new ObjectMapper().readTree(saved.getValue().getAttributes());
        assertThat(attributes.has("openjiuwen.subagent.sub_agent_url")).isFalse();
        assertThat(attributes.has("openjiuwen.future.customer_payload")).isFalse();
        assertThat(attributes.path("gen_ai.tool.result").asText())
                .contains("138****5678", "110***********123X", "6222 **** **** 1234", "[REDACTED_KEY]")
                .doesNotContain("13812345678", "11010519900101123X", "6222021234561234", "sk-live-secret-key");
        assertThat(harness.ledger().pendingCount(
                "jiuwen", "openjiuwen.subagent.sub_agent_url", "DROPPED_KEY")).isEqualTo(1);
        assertThat(harness.ledger().pendingCount(
                "jiuwen", "openjiuwen.future.customer_payload", "UNCLASSIFIED_KEY")).isEqualTo(1);
    }

    private Harness newHarness() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SystemDirectory directory = new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return List.of(new RegisteredSystem(
                        "jiuwen", "openjiuwen-v1", Set.of("jiuwen-agent"), "demo", "ACTIVE", null));
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return Optional.empty();
            }
        };
        SpanRepository spans = mock(SpanRepository.class);
        LogRepository logs = mock(LogRepository.class);
        when(spans.existsByTraceIdAndSpanId(anyString(), anyString())).thenReturn(false);
        when(spans.findDistinctSystemKeysByTraceId(anyString())).thenReturn(List.of());
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        OtlpParserService parser = new OtlpParserService(
                mock(RedisMetricsService.class), mock(MetricsAggRepository.class), spans,
                logs, new ObjectMapper(), mock(MetricIngestPort.class), catalog,
                mock(MetricCompatibilityGuard.class), false, new SystemResolver(directory), directory,
                new SemanticMappingRepository(catalog), ledger, new IngestMaskingPolicy(), false);
        return new Harness(parser, spans, logs, ledger);
    }

    private OtlpTracePayload traceWithAttributes(List<OtlpMetricPayload.Attribute> attributes) {
        OtlpMetricPayload.Resource resource = new OtlpMetricPayload.Resource();
        resource.setAttributes(List.of(stringAttribute("service.name", "jiuwen-agent")));
        OtlpTracePayload.Span span = new OtlpTracePayload.Span();
        span.setTraceId("0123456789abcdef0123456789abcdef");
        span.setSpanId("0123456789abcdef");
        span.setName("agent.run");
        span.setStartTimeUnixNano("1756200000000000000");
        span.setEndTimeUnixNano("1756200001000000000");
        span.setAttributes(attributes);
        OtlpTracePayload.ScopeSpan scopeSpan = new OtlpTracePayload.ScopeSpan();
        scopeSpan.setSpans(List.of(span));
        OtlpTracePayload.ResourceSpan resourceSpan = new OtlpTracePayload.ResourceSpan();
        resourceSpan.setResource(resource);
        resourceSpan.setScopeSpans(List.of(scopeSpan));
        OtlpTracePayload payload = new OtlpTracePayload();
        payload.setResourceSpans(List.of(resourceSpan));
        return payload;
    }

    private OtlpLogPayload logWithAttributes(List<OtlpMetricPayload.Attribute> attributes) {
        OtlpMetricPayload.Resource resource = new OtlpMetricPayload.Resource();
        resource.setAttributes(List.of(stringAttribute("service.name", "jiuwen-agent")));
        OtlpLogPayload.LogBody body = new OtlpLogPayload.LogBody();
        body.setStringValue("normal event");
        OtlpLogPayload.LogRecord record = new OtlpLogPayload.LogRecord();
        record.setTimeUnixNano("1756200000000000000");
        record.setSeverityText("INFO");
        record.setBody(body);
        record.setAttributes(attributes);
        OtlpLogPayload.ScopeLog scope = new OtlpLogPayload.ScopeLog();
        scope.setLogRecords(List.of(record));
        OtlpLogPayload.ResourceLog resourceLog = new OtlpLogPayload.ResourceLog();
        resourceLog.setResource(resource);
        resourceLog.setScopeLogs(List.of(scope));
        OtlpLogPayload payload = new OtlpLogPayload();
        payload.setResourceLogs(List.of(resourceLog));
        return payload;
    }

    private OtlpMetricPayload.Attribute stringAttribute(String key, String value) {
        OtlpMetricPayload.Value attributeValue = new OtlpMetricPayload.Value();
        attributeValue.setStringValue(value);
        OtlpMetricPayload.Attribute attribute = new OtlpMetricPayload.Attribute();
        attribute.setKey(key);
        attribute.setValue(attributeValue);
        return attribute;
    }

    private record Harness(
            OtlpParserService parser, SpanRepository spans, LogRepository logs, MetricRejectionLedger ledger) {
    }
}
