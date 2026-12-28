package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.repository.SpanRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.model.SpanEntity;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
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
        return service(q -> MetricQueryResult.noData(q, "window-fixture"));
    }

    private AgentPerformanceService service(MetricQueryPort data) {
        var mapper = new ObjectMapper();
        var adapter = new ScopedAuxiliaryMetrics(q -> {
            queries.add(q);
            return data.query(q);
        }, new BackendMetricCatalog(), mapper);
        var service = new AgentPerformanceService(null, spans, null, mapper);
        ReflectionTestUtils.setField(service, "scopedMetrics", adapter);
        return service;
    }

    @Test void equalLengthWindowsNeverServeThePreviousResultAndRespectTheUpperBound() {
        var a = modelSpan("a", "{\"gen_ai.operation.name\":\"chat\",\"ai.token.input\":5,\"ai.token.output\":2}");
        var b = modelSpan("b", "{\"gen_ai.operation.name\":\"chat\",\"ai.token.input\":9,\"ai.token.output\":3}");
        a.setStartTime(end.minusSeconds(600));
        b.setStartTime(end.minusSeconds(300));
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
                .thenReturn(List.of(a,b), List.of(b));
        var reader = service();
        for (int offset : List.of(600, 300, 600)) {
            var response = reader.getPerformance(end.minusSeconds(offset), end.minusSeconds(offset - 300), "llm", scope);
            assertThat(((Map<?,?>) response.get("kpis")).get("totalTokens")).isEqualTo(offset == 600 ? 7L : 12L);
        }
    }

    @Test void modelCallUsageOwnsBothDimensionsEvenIfABucketIsLargerOrMissingACall() {
        var first = modelSpan("provider", """
                {"gen_ai.operation.name":"chat","gen_ai.request.model":"qwen","agent_id":"sales",
                 "gen_ai.usage.input_tokens":100,"gen_ai.usage.output_tokens":20}
                """);
        var second = modelSpan("router", """
                {"gen_ai.operation.name":"chat","gen_ai.request.model":"qwen","agent_id":"routing",
                 "ai.token.input":30,"ai.token.output":4}
                """);
        var aux = modelSpan("ranking", """
                {"ai.aux.kind":"RECOMMENDATION","gen_ai.operation.name":"chat","ai.token.input":1000,"ai.token.output":100}
                """);
        when(spans.findModelAnalyticsSpans(any(),any(),any()))
                .thenReturn(List.of(first, second, first, aux));
        for (double bucket : List.of(100d, 9999d)) {
            var s = service(q -> {
                if (!q.metricId().equals("RUN-011")) return MetricQueryResult.noData(q, "test");
                return new MetricQueryResult(q.metricId(), q.canonicalName(), q.window(),
                        List.of(tokenPoint("mbank-demo", true, bucket, Map.of("agent_id","other-label"))),
                        MetricDataStatus.FRESH,end,0,"test");
            });
            for (String dim : List.of("agent","llm")) {
                var response = s.getPerformance(end.minusSeconds(300),end,dim,scope);
                var kpis = (Map<?,?>)response.get("kpis");
                assertThat(kpis.get("totalCalls")).isEqualTo(2L);
                assertThat(kpis.get("totalTokens")).isEqualTo(154L);
                assertThat(kpis.get("inputTokens")).isEqualTo(130L);
                assertThat(kpis.get("outputTokens")).isEqualTo(24L);
                var rows = (List<?>) ((Map<?,?>)response.get("tables")).get(dim);
                assertThat(rows.stream().mapToLong(x -> (Long)((Map<?,?>)x).get("totalTokens")).sum()).isEqualTo(154L);
            }
        }
    }

    @Test void missingUsageCannotBeFilledByAnUnrelatedBucketOrAnotherCall() {
        var a = modelSpan("one", "{\"gen_ai.operation.name\":\"chat\",\"ai.token.input\":9}");
        var b = modelSpan("two", "{\"gen_ai.operation.name\":\"chat\",\"ai.token.output\":2}");
        when(spans.findModelAnalyticsSpans(any(),any(),any())).thenReturn(List.of(a,b));
        var s = service();
        for (String dim : List.of("agent","llm")) {
            var kpis = (Map<?,?>)s.getPerformance(null,end,dim,scope).get("kpis");
            assertThat(kpis.get("totalCalls")).isEqualTo(2L);
            assertThat(kpis.get("totalTokens")).isNull();
            assertThat(kpis.get("reportedTokens")).isNull();
            assertThat(kpis.get("inputTokens")).isEqualTo(9L);
            assertThat(kpis.get("outputTokens")).isEqualTo(2L);
        }
    }

    @Test void reportedSubtotalIncludesFailedCallsWithUsageButNeverGuessesMissingTokens() {
        var a = modelSpan("a", """
                {"gen_ai.operation.name":"chat","ai.token.input":9,"ai.token.output":2}
                """);
        a.setStatusCode("ERROR");
        var b = modelSpan("b", """
                {"gen_ai.operation.name":"chat"}
                """);
        when(spans.findModelAnalyticsSpans(any(),any(),any())).thenReturn(List.of(a,b));
        var kpis = (Map<?,?>)service().getPerformance(null,end,"llm",scope).get("kpis");
        assertThat(kpis.get("totalTokens")).isNull();
        assertThat(kpis.get("reportedTokens")).isEqualTo(11L);
        assertThat(kpis.get("reportedTokenCalls")).isEqualTo(1L);
    }

    @Test void aNativeRollingPointAtTheLeftEdgeBelongsToThePreviousWindow() {
        var s = service(q -> {
            if (!q.metricId().equals("RUN-011")) return MetricQueryResult.noData(q, "test");
            var previous = new MetricPoint(end.minusSeconds(300), 1200d, null, null, null, null,
                    null, Map.of("model", "qwen"), "mbank-demo");
            return new MetricQueryResult(q.metricId(), q.canonicalName(), q.window(),
                    List.of(previous, tokenPoint("mbank-demo", true, 15d, Map.of())),
                    MetricDataStatus.FRESH, end, 0, "test");
        });
        var kpis = (Map<?,?>)s.getPerformance(end.minusSeconds(300), end, "llm", scope).get("kpis");
        assertThat(kpis.get("inputTokens")).isEqualTo(15L);
        assertThat(kpis.get("totalCalls")).isNull();
    }

    @Test void aReportedTotalNeedsNoInventedSplitAndMalformedTotalsRemainUnknown() {
        var total = modelSpan("total", "{\"gen_ai.operation.name\":\"chat\",\"ai.token.total\":42}");
        var invalid = modelSpan("bad", """
                {"gen_ai.operation.name":"chat","ai.token.input":10,"ai.token.output":1,"ai.token.total":12}
                """);
        when(spans.findModelAnalyticsSpans(any(),any(),any()))
                .thenReturn(List.of(total), List.of(invalid));
        var kpis = (Map<?,?>)service().getPerformance(null,end,"llm",scope).get("kpis");
        assertThat(kpis.get("totalTokens")).isEqualTo(42L);
        assertThat(kpis.get("inputTokens")).isNull();
        assertThat(kpis.get("outputTokens")).isNull();
        assertThat(((Map<?,?>)service().getPerformance(null,end,"llm",scope).get("kpis")).get("totalTokens")).isNull();
    }

    @Test void assignsNativeTokenFactsToTheDeclaredAgentWithoutGuessingUnattributedUsage() {
        String jiuwen = "mobile-bank-jiuwen-java";
        var model = modelSpan("jiuwen-model", """
                {"gen_ai.operation.name":"chat","gen_ai.request.model":"qwen","agent_id":"wealth",
                 "gen_ai.usage.input_tokens":100,"gen_ai.usage.output_tokens":40}
                """);
        model.setSystemKey(jiuwen);
        var service = service(q -> {
            boolean input = "RUN-011".equals(q.metricId());
            if (!input && !"RUN-012".equals(q.metricId())) return MetricQueryResult.noData(q, "window-fixture");
            return new MetricQueryResult(q.metricId(), q.canonicalName(), q.window(), List.of(
                    tokenPoint(jiuwen, input, input ? 100d : 40d, Map.of("agent_id", "wealth")),
                    tokenPoint("mbank-demo", input, input ? 60d : 20d, Map.of("agent_id", "wealth")),
                    tokenPoint(jiuwen, input, input ? 12d : 4d,
                            Map.of("gen_ai.agent.name", "named-router", "agent_id", "id-alias")),
                    tokenPoint(jiuwen, input, input ? 8d : 2d, Map.of())
            ), MetricDataStatus.FRESH, end, 0, "window-fixture");
        });
        var bothSystems = new SystemQueryScope(null, Set.of(jiuwen, "mbank-demo"));

        var agent = service.getPerformance(null, end, "agent", bothSystems);
        @SuppressWarnings("unchecked")
        var agentTables = (Map<String, List<Map<String, Object>>>) agent.get("tables");
        assertThat(agentTables.get("agent")).extracting(row -> row.get("agent"), row -> row.get("inputTokens"),
                row -> row.get("outputTokens"), row -> row.get("totalTokens")).containsExactlyInAnyOrder(
                        tuple(jiuwen + "/wealth", 100L, 40L, 140L),
                        tuple("mbank-demo/wealth", 60L, 20L, 80L),
                        tuple(jiuwen + "/named-router", 12L, 4L, 16L));

        var llm = service.getPerformance(null, end, "llm", bothSystems);
        var token = service.getPerformance(null, end, "token", bothSystems);
        assertThat(token.get("kpis")).isEqualTo(llm.get("kpis"));
        assertThat(token.get("usageByIntent")).isEqualTo(llm.get("usageByIntent"));
        @SuppressWarnings("unchecked")
        var llmTables = (Map<String, List<Map<String, Object>>>) llm.get("tables");
        assertThat(llmTables.get("llm")).extracting(row -> row.get("model"), row -> row.get("inputTokens"),
                row -> row.get("outputTokens")).containsExactlyInAnyOrder(
                        tuple(jiuwen + "/qwen", 120L, 46L), tuple("mbank-demo/qwen", 60L, 20L));
        assertThat(queries).allSatisfy(query -> assertThat(query.grantedSystemKeys()).containsExactlyInAnyOrder(jiuwen, "mbank-demo"));

        // Once one system has collected calls, the other must retain its native-only usage.
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
                .thenReturn(List.of(model));
        service.invalidateCache();
        for (String dim : List.of("agent", "llm")) {
            var response = service.getPerformance(null, end, dim, bothSystems);
            assertThat(((Map<?,?>)response.get("kpis")).get("totalTokens")).isEqualTo(220L);
            var rows = (List<?>)((Map<?,?>)response.get("tables")).get(dim);
            assertThat(rows.stream().map(r -> (String)((Map<?,?>)r).get("tokenSource")))
                    .containsExactlyInAnyOrder("COLLECTED_CALLS", "METRIC");
        }
    }

    private MetricPoint tokenPoint(String system, boolean input, double value, Map<String, String> labels) {
        var tags = new LinkedHashMap<>(labels);
        tags.put("gen_ai.request.model", "qwen");
        tags.put("gen_ai.token.type", input ? "input" : "output");
        return new MetricPoint(end, value, null, null, null, null, null, tags, system);
    }

    @Test void streamingHistogramAliasRetainsUnpairedFirstTokens() {
        var attrs = """
                {"gen_ai.operation.name":"chat","gen_ai.request.model":"example","agent.name":"demo",
                 "streaming":true,"gen_ai.client.operation.time_to_first_chunk":300.5,"gen_ai.usage.output_tokens":10}
                """;
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
                .thenReturn(List.of(modelSpan("paired", attrs), modelSpan("single", attrs.replace(":10}", ":1}")),
                        modelSpan("sync", attrs.replace("true", "false")), modelSpan("invalid", attrs.replace("300.5", "901"))));
        var response = service().getPerformance(null, end, "agent", scope);
        @SuppressWarnings("unchecked")
        var tables = (Map<String, List<Map<String, Object>>>) response.get("tables");
        assertThat(tables.get("agent")).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("streamTtftSamples", 2).containsEntry("streamTtftP50", 300.5d)
                .containsEntry("pairedSamples", 1).containsEntry("tpotP50", 49.95d));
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
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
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
                .containsEntry("pairedTtftP99", 300d)
                .containsEntry("tpotP50", 50d));
    }

    @Test void pairsProviderFallbackOnlyWhenItsDispatchFitsTheStoredSpanClock() {
        Instant started = end.minusSeconds(2);
        var aligned = providerSpan("aligned", started, started.plusMillis(120), started.plusMillis(920));
        var historicalClockShift = providerSpan("clock-shift", started, started.minusSeconds(3600), started.plusMillis(920));
        var missingSpanStart = providerSpan("missing-start", null, started, started.plusMillis(920));
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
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
                .containsEntry("pairedTtftP99", 300d)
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
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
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
        var nextRead = service();
        ReflectionTestUtils.setField(nextRead, "sessionTurns", turns);
        assertThat(nextRead.getPerformance(null, end, "llm", scope).get("usageByIntent")).isEqualTo(List.of());
    }

    @Test void includesOwnedSpringCallsWithUniqueTurnsWithoutChangingModelKpis() {
        var first = springSpan("first", "trace-one", null, "ContextRouter-LLM:qwen", 30, 4);
        var second = springSpan("second", "trace-one", null, "extractParams-LLM:qwen", 18, 6);
        var third = springSpan("third", "trace-two", null, "planNode-LLM:qwen", 70, 9);
        var retrieval = springSpan("rag", "trace-one", null, "RAG:retrieve", 800, 60);
        var fromNextBucket = springSpan("from-tail", "trace-one", null, "ContextRouter-LLM:qwen", 30, 4);
        fromNextBucket.setStartTime(end);
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
                .thenReturn(List.of(first, second, third, retrieval, fromNextBucket));
        var service = service();
        var turns = installTurns(service);
        when(turns.insightRouteAgentTurns(List.of("mbank-demo"), end.minusSeconds(86400), end, Pageable.unpaged()))
                .thenReturn(List.of(new Object[]{"mbank-demo", "BILL", null, "trace-one"},
                                    new Object[]{"mbank-demo", "WEALTH", null, "trace-two"}));

        var response = service.getPerformance(null, end, "llm", scope);
        assertThat(response.get("usageByIntent")).isEqualTo(List.of(
                new AgentPerformanceService.IntentUsage("mbank-demo", "BILL", "qwen", 48L, 10L, 2, 2, 2),
                new AgentPerformanceService.IntentUsage("mbank-demo", "WEALTH", "qwen", 70L, 9L, 1, 1, 1)));
        @SuppressWarnings("unchecked")
        var llmRows = (List<Map<String, Object>>) ((Map<String, Object>) response.get("tables")).get("llm");
        assertThat(llmRows).hasSize(1);
        assertThat(llmRows.get(0)).containsEntry("model", "mbank-demo/qwen").containsEntry("calls", 3L);
        assertHistoricalWindow();
    }

    @Test void excludesSpringCallsWithoutUniqueSameSystemTurnOrExplicitModelOwner() {
        var foreignTurn = springSpan("foreign", "trace-foreign", null, "planNode-LLM:qwen", 10, 5);
        var ambiguous = springSpan("ambiguous", "trace-reused", null, "planNode-LLM:qwen", 10, 5);
        var guessed = springSpan("model-guessed", "trace-exact", null, "planNode-LLM:other", 10, 5);
        var missing = springSpan("no-model", "trace-exact", null, "planNode-LLM:qwen", 10, 5);
        missing.setAttributes("{\"ai.token.input\":10,\"ai.token.output\":5}");
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
                .thenReturn(List.of(foreignTurn, ambiguous, guessed, missing));
        var service = service();
        var turns = installTurns(service);
        when(turns.insightRouteAgentTurns(anyList(), any(), any(), eq(Pageable.unpaged())))
                .thenReturn(List.of(new Object[]{"mobile-bank-jiuwen-java", "WEALTH", null, "trace-foreign"},
                    new Object[]{"mbank-demo", "TRANSFER", null, null},
                    new Object[]{"mbank-demo", "WEALTH", null, "trace-exact"}));

        assertThat(service.getPerformance(null, end, "llm", scope).get("usageByIntent")).isEqualTo(List.of());
    }

    @Test void retainsOneTokenOwnerAcrossNestedTracingAndKeepsIndependentSameModelSpans() {
        var wrapper = springSpan("wrapper", "trace", null, "router-LLM:qwen", 20, 6);
        var provider = modelSpan("nested-provider", """
                {"gen_ai.operation.name":"chat","gen_ai.response.model":"qwen",
                 "gen_ai.usage.input_tokens":20,"gen_ai.usage.output_tokens":6}
                """);
        provider.setParentSpanId("wrapper");
        var nestedWrapper = springSpan("nested-wrapper", "trace", "nested-provider", "client-LLM:qwen", 20, 6);
        var independent = springSpan("independent", "trace", null, "router-LLM:qwen", 9, 2);
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
                .thenReturn(List.of(wrapper, provider, nestedWrapper, independent));
        var service = service();
        var turns = installTurns(service);
        when(turns.insightTraceIntents(any(), any(), any())).thenReturn(
                List.<Object[]>of(new Object[]{"mbank-demo", "trace", "WEALTH"}));
        when(turns.insightRouteAgentTurns(anyList(), any(), any(), eq(Pageable.unpaged()))).thenReturn(
                List.<Object[]>of(new Object[]{"mbank-demo", "WEALTH", null, "trace"}));

        assertThat(service.getPerformance(null, end, "llm", scope).get("usageByIntent")).isEqualTo(List.of(
                new AgentPerformanceService.IntentUsage("mbank-demo", "WEALTH", "qwen", 29L, 8L, 2, 2, 2)));
        for (String dim : List.of("llm", "agent")) {
            var kpis = (Map<?,?>)service.getPerformance(null, end, dim, scope).get("kpis");
            assertThat(kpis.get("totalCalls")).isEqualTo(2L);
            assertThat(kpis.get("totalTokens")).isEqualTo(37L);
        }
    }

    private SessionTurnRepository installTurns(AgentPerformanceService service) {
        var turns = mock(SessionTurnRepository.class);
        ReflectionTestUtils.setField(service, "sessionTurns", turns);
        return turns;
    }

    private SpanEntity springSpan(String id, String trace, String parent, String name, int input, int output) {
        var span = modelSpan(id, """
                {"model.name":"qwen","ai.token.input":%d,"ai.token.output":%d}
                """.formatted(input, output));
        span.setTraceId(trace);
        span.setParentSpanId(parent);
        span.setKind("INTERNAL");
        span.setOperationName(name);
        span.setStartTime(end.minusSeconds(30));
        return span;
    }

    @Test void dispatchIsNotALegacyLayerModelButItsChildStillCountsForBothViews() {
        var dispatch = modelSpan("dispatch", """
                {"gen_ai.operation.name":"invoke_agent","agent.name":"rights"}
                """);
        dispatch.setOperationName("L2:SubGraphRouter rights");
        dispatch.setKind("INTERNAL");
        dispatch.setStatusCode("OK");
        var call = modelSpan("call", """
                {"gen_ai.operation.name":"chat","gen_ai.request.model":"m"}
                """);
        call.setParentSpanId("dispatch");
        call.setStatusCode("ERROR");
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
                .thenReturn(List.of(dispatch, call));
        for (String dimension : List.of("agent", "llm")) {
            var kpis = (Map<?, ?>) service().getPerformance(null, end, dimension, scope).get("kpis");
            assertThat(kpis.get("totalCalls")).isEqualTo(1L);
            assertThat(kpis.get("errorRate")).isEqualTo(100.0);
        }
    }

    @Test void retrievalAndToolsDoNotInflateModelCallsEvenWithGenAiKind() {
        var samples = new java.util.ArrayList<SpanEntity>();
        for (String op : List.of("embed", "embedding", "embeddings", "RERANK", "chat")) {
            samples.add(modelSpan(op, "{\"agent.name\":\"bank\",\"gen_ai.operation.name\":\"" + op + "\"}"));
        }
        samples.add(modelSpan("search", "{\"agent.name\":\"bank\",\"ai.span.kind\":\"RAG\"}"));
        samples.add(modelSpan("lookup", "{\"agent.name\":\"bank\",\"ai.span.kind\":\"TOOL\"}"));
        samples.forEach(span -> span.setKind("GEN_AI"));
        when(spans.findModelAnalyticsSpans(any(), any(), any()))
                .thenReturn(samples);
        for (String dimension : List.of("agent", "llm")) {
            var kpis = (Map<?, ?>) service().getPerformance(null, end, dimension, scope).get("kpis");
            assertThat(kpis.get("totalCalls")).isEqualTo(1L);
        }
    }

    private SpanEntity modelSpan(String id, String attrs) {
        var span = new SpanEntity();
        span.setSystemKey("mbank-demo");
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
        assertThatThrownBy(() -> service.getPerformance(end.minus(Duration.ofDays(90)).minusSeconds(1), end, "llm", scope))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("range");
        assertThat(queries).isEmpty();
    }
}
