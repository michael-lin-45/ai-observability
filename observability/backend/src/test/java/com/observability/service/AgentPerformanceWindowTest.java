package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.repository.SpanRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.model.SpanEntity;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentPerformanceWindowTest {
    private final List<MetricQuery> queries = new ArrayList<>();
    private final SystemQueryScope scope = new SystemQueryScope("mbank-demo", Set.of("mbank-demo"));
    private final Instant end = Instant.parse("2025-01-02T00:00:00Z");

    private final SpanRepository spans = mock(SpanRepository.class);

    private AgentPerformanceService service() {
        var mapper = new ObjectMapper();
        var adapter = new ScopedAuxiliaryMetrics(q -> {
            queries.add(q);
            return MetricQueryResult.noData(q, "window-fixture");
        }, new BackendMetricCatalog(), mapper);
        var service = new AgentPerformanceService(null, spans, null, mapper);
        ReflectionTestUtils.setField(service, "scopedMetrics", adapter);
        return service;
    }
    @Test void onlyPairsStreamingTextWithObservedOutputTokens() {
        var streamed = modelSpan("stream", """
                {"gen_ai.operation.name":"chat","gen_ai.response.model":"qwen","agent.name":"wealth",
                 "ai.llm.streaming.first_text_ms":300,"ai.llm.streaming.total_ms":800,"ai.token.output":10}
                """);
        var sync = modelSpan("sync", """
                {"gen_ai.operation.name":"chat","gen_ai.response.model":"qwen","agent.name":"wealth",
                 "llm.first_token_time":100,"ai.token.output":10}
                """);
        when(spans.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(any(), any(), any()))
                .thenReturn(List.of(streamed, sync));
        var service = service();
        var response = service.getPerformance(null, end, "agent", scope);
        @SuppressWarnings("unchecked")
        var tables = (Map<String, List<Map<String, Object>>>) response.get("tables");
        assertThat(tables.get("agent")).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("agent", "mbank-demo/wealth")
                .containsEntry("calls", 2L)
                .containsEntry("outputTokens", 20L)
                .containsEntry("inputTokens", null)
                .containsEntry("pairedSamples", 1)
                .containsEntry("pairedTtftP50", 300d)
                .containsEntry("tpotP50", 50d));
    }

    @Test void pairsProviderFallbackOnlyWhenItsDispatchFitsTheStoredSpanClock() {
        Instant started = end.minusSeconds(2);
        var aligned = providerSpan("aligned", started, started.plusMillis(120), started.plusMillis(920));
        var historicalClockShift = providerSpan("clock-shift", started, started.minusSeconds(3600), started.plusMillis(920));
        var missingSpanStart = providerSpan("missing-start", null, started, started.plusMillis(920));
        when(spans.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(any(), any(), any()))
                .thenReturn(List.of(aligned, historicalClockShift, missingSpanStart));

        var response = service().getPerformance(null, end, "agent", scope);
        @SuppressWarnings("unchecked")
        var tables = (Map<String, List<Map<String, Object>>>) response.get("tables");
        assertThat(tables.get("agent")).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("agent", "mbank-demo/wealth")
                .containsEntry("calls", 3L)
                .containsEntry("outputTokens", 30L)
                .containsEntry("latencySampleCount", 3)
                .containsEntry("pairedSamples", 1)
                .containsEntry("pairedTtftP50", 300d)
                .containsEntry("tpotP50", 50d));
    }

    private SpanEntity providerSpan(String id, Instant start, Instant dispatch, Instant endTime) {
        var span = modelSpan(id, """
                {"gen_ai.operation.name":"chat","gen_ai.response.model":"qwen","agent.name":"wealth",
                 "bank.model.first_output.source":"PROVIDER_STREAM_FIRST_EFFECTIVE_OUTPUT_V1",
                 "bank.model.first_output.kind":"TEXT","bank.model.dispatch.epoch_ns":%d,
                 "gen_ai.client.operation.time_to_first_chunk_ms":300,"gen_ai.usage.output_tokens":10}
                """.formatted(dispatch.toEpochMilli() * 1_000_000L));
        span.setStartTime(start);
        span.setEndTime(endTime);
        return span;
    }

    @Test void groupsMeasuredTokensOnlyWhenAStoredIntentMatchesTheSameTraceAndSystem() {
        when(spans.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(any(), any(), any()))
                .thenReturn(List.of(modelSpan("stream", """
                        {"gen_ai.operation.name":"chat","gen_ai.response.model":"qwen","ai.token.output":10}
                        """)));
        var service = service();
        var turns = mock(SessionTurnRepository.class);
        ReflectionTestUtils.setField(service, "sessionTurns", turns);
        when(turns.insightTraceIntents(any(), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{"mbank-demo", "trace", "WEALTH_INTERPRET"}));
        assertThat(service.getPerformance(null, end, "llm", scope).get("usageByIntent"))
                .isEqualTo(List.of(new AgentPerformanceService.IntentUsage(
                        "mbank-demo", "WEALTH_INTERPRET", "qwen", null, 10L, 1, 0, 1)));
        when(turns.insightTraceIntents(any(), any(), any())).thenReturn(List.of(
                new Object[]{"mbank-demo", "trace", "WEALTH_INTERPRET"},
                new Object[]{"mbank-demo", "trace", "TRANSFER"}));
        assertThat(service.getPerformance(null, end, "llm", scope).get("usageByIntent")).isEqualTo(List.of());
    }

    private SpanEntity modelSpan(String id, String attrs) {
        var span = new SpanEntity();
        span.setTraceId("trace");
        span.setSpanId(id);
        span.setKind("CLIENT");
        span.setDurationMs(800L);
        span.setAttributes(attrs);
        return span;
    }

    private void assertHistoricalWindow() {
        assertThat(queries).hasSize(3).allSatisfy(q -> {
            assertThat(q.to()).isEqualTo(end);
            assertThat(q.from()).isEqualTo(end.minusSeconds(86400));
            assertThat(q.grantedSystemKeys()).containsExactly("mbank-demo");
        });
    }
    @Test void performanceAnchorsOmittedStartToHistoricalEnd() {
        service().getPerformance(null, end, "llm", scope);
        assertHistoricalWindow();
    }
    @Test void boxplotAnchorsOmittedStartToHistoricalEnd() {
        service().getBoxplotData(null, end, "llm", scope);
        assertHistoricalWindow();
    }
    @Test void scatterAnchorsOmittedStartToHistoricalEnd() {
        service().getScatterData(null, end, "llm", scope);
        assertHistoricalWindow();
    }
    @Test void omittedRangeIsExactly24HoursForAllThreeViews() {
        var service = service();
        service.getPerformance(null, null, "llm", scope);
        service.getBoxplotData(null, null, "llm", scope);
        service.getScatterData(null, null, "llm", scope);
        assertThat(queries).hasSize(9).allSatisfy(q ->
                assertThat(Duration.between(q.from(), q.to())).isEqualTo(Duration.ofHours(24)));
    }
    @Test void explicitOversizedRangeIsNotSilentlyTruncated() {
        var service = service();
        assertThatThrownBy(() -> service.getPerformance(end.minusSeconds(86401), end, "llm", scope))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("range");
        assertThat(queries).isEmpty();
    }
}
