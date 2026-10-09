package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.SpanNodeVO;
import com.observability.dto.TraceDetailVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Actual SDK OTLP span events are structured JSON, not string-valued attributes. */
class TraceStructuredAttributesTest {
    private static final String TRACE = "native-structured-trace";
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void modelAttributesSurviveStructuredEventsAndEnterTheWaterfall() throws Exception {
        String attributes = mapper.writeValueAsString(Map.of(
                "gen_ai.operation.name", "chat",
                "gen_ai.request.model", "native-local-model",
                "otel.events", List.of(Map.of("name", "context.window", "timeUnixNano", "1791167021320000000"))));
        TraceDetailVO detail = detail(attributes);
        SpanNodeVO model = detail.getSpanTree().get(0);
        assertThat(model.getAttributes()).containsEntry("gen_ai.operation.name", "chat")
                .containsEntry("gen_ai.request.model", "native-local-model");
        assertThat(mapper.readTree(model.getAttributes().get("otel.events")).get(0).get("name").asText())
                .isEqualTo("context.window");
        assertThat(model.getSpanKind()).isEqualTo("GEN_AI");
        assertThat(detail.getWaterfallSpans()).hasSize(1);
    }

    @Test
    void structuredValuesDoNotEraseNumericBooleanOrNormalizedIdentity() throws Exception {
        String attributes = "{\"session_id\":\" owner-a \",\"gen_ai.operation.name\":\"chat\","
                + "\"gen_ai.request.model\":\"real-request-model\",\"attempt\":2,\"stream\":true,"
                + "\"optional\":null,\"context\":{\"observed\":true},\"otel.events\":[]}";
        SpanNodeVO span = detail(attributes).getSpanTree().get(0);
        assertThat(span.getAttributes()).containsEntry("attempt", "2")
                .containsEntry("stream", "true").containsEntry("session_id", "owner-a")
                .containsEntry("context", "{\"observed\":true}").containsEntry("optional", null);
    }

    @Test
    void eventsAloneDoNotInventModelSemantics() throws Exception {
        SpanNodeVO span = detail("{\"otel.events\":[{\"name\":\"observed\"}]}").getSpanTree().get(0);
        assertThat(span.getAttributes()).containsKey("otel.events");
        // Deliberately named llm.call: semantic classification must not guess.
        assertThat(span.getSpanKind()).isEqualTo("OTHER");
    }

    private TraceDetailVO detail(String attributes) {
        SpanEntity span = new SpanEntity();
        span.setTraceId(TRACE);
        span.setSpanId("model-span");
        span.setSystemKey("native-jiuwen");
        span.setServiceName("native-jiuwen-e2e");
        span.setOperationName("llm.call");
        span.setKind("CLIENT");
        span.setStartTime(Instant.ofEpochMilli(100));
        span.setEndTime(Instant.ofEpochMilli(200));
        span.setDurationMs(100L);
        span.setStatusCode("OK");
        span.setAttributes(attributes);
        SpanRepository repository = mock(SpanRepository.class);
        when(repository.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(span));
        return new TraceQueryService(repository, mock(SessionRepository.class),
                mock(SessionTurnRepository.class), mock(RedisMetricsService.class), mapper).getTraceDetail(TRACE);
    }

    @Test
    void tokenCountsSurviveStructuredEventsWithoutDoubleCountingAliases() {
        var token = detail("{\"gen_ai.operation.name\":\"chat\",\"ai.token.input\":7,"
                + "\"gen_ai.usage.input_tokens\":7,\"gen_ai.usage.output_tokens\":3,\"otel.events\":[]}")
                .getSpanTree().get(0).getTokenBreakdown();
        assertThat(token).isNotNull();
        assertThat(token.getInputTokens()).isEqualTo(7);
        assertThat(token.getOutputTokens()).isEqualTo(3);
    }

    @Test
    void explicitlyZeroTokenCountsAreNotTheSameAsNoTokenEvidence() {
        assertThat(detail("{\"gen_ai.usage.input_tokens\":0,\"gen_ai.usage.output_tokens\":0}")
                .getSpanTree().get(0).getTokenBreakdown()).isNotNull();
        assertThat(detail("{\"otel.events\":[]}").getSpanTree().get(0).getTokenBreakdown()).isNull();
    }

    @Test
    void malformedJsonRemainsUnavailableRatherThanInventedSemantics() {
        SpanNodeVO span = detail("{broken").getSpanTree().get(0);
        assertThat(span.getAttributes()).isEmpty();
        assertThat(span.getSpanKind()).isEqualTo("OTHER");
    }
}
