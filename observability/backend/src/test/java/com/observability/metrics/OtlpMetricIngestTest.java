package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class OtlpMetricIngestTest {

    @Test
    void histogramBecomesOneGovernedAuthoritativeFact() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MetricIngestResult.INSERTED);
        RedisMetricsService redis = mock(RedisMetricsService.class);
        MetricsAggRepository legacyRepository = mock(MetricsAggRepository.class);
        MetricCompatibilityGuard compatibilityGuard = successfulGuard();
        OtlpParserService parser = new OtlpParserService(
                redis,
                legacyRepository,
                mock(SpanRepository.class),
                mock(LogRepository.class),
                objectMapper,
                metricIngestPort,
                new BackendMetricCatalog(),
                compatibilityGuard,
                true,
                com.observability.support.RegisteredOtlpFixture.resolver("mobile-ai-bank-agent"), null,
                new com.observability.metrics.catalog.SemanticMappingRepository(new BackendMetricCatalog()),
                com.observability.metrics.MetricRejectionLedger.memoryOnly(), new com.observability.ingest.IngestMaskingPolicy(), false);

        OtlpMetricPayload payload = payload(objectMapper);

        assertThat(parser.parseMetrics(payload)).isEqualTo(1);

        ArgumentCaptor<MetricObservation> captor = ArgumentCaptor.forClass(MetricObservation.class);
        verify(metricIngestPort, times(1)).ingest(captor.capture());
        MetricObservation fact = captor.getValue();
        assertThat(fact.metricId()).isEqualTo("RUN-005");
        assertThat(fact.canonicalName()).isEqualTo("gen_ai.client.operation.duration");
        assertThat(fact.window()).isEqualTo("raw");
        assertThat(fact.windowStart()).isEqualTo(Instant.parse("2026-08-25T09:59:00Z"));
        assertThat(fact.windowEnd()).isEqualTo(Instant.parse("2026-08-25T10:04:00Z"));
        assertThat(fact.value()).isEqualTo(500.0);
        assertThat(fact.count()).isEqualTo(4.0);
        assertThat(fact.sum()).isEqualTo(2_000.0);
        assertThat(fact.p50()).isGreaterThan(0.0);
        assertThat(fact.p95()).isGreaterThanOrEqualTo(fact.p50());
        assertThat(fact.p99()).isGreaterThanOrEqualTo(fact.p95());
        assertThat(fact.tags()).containsEntry("model", "bank-model-v1");
        assertThat(fact.tags()).doesNotContainKey("ai.metric.id");
        assertThat(fact.instrument()).isEqualTo(MetricInstrument.TIMER);
        assertThat(fact.temporality()).isEqualTo(MetricAggregationTemporality.CUMULATIVE);
        assertThat(fact.explicitBounds()).containsExactly(100.0, 500.0, 1_000.0);
        assertThat(fact.bucketCounts()).containsExactly(0L, 1L, 2L, 1L);
        assertThat(fact.fingerprint()).hasSize(64);
        assertThat(fact.status()).isEqualTo(MetricDataStatus.FRESH);
        verify(legacyRepository, times(1)).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void timeToFirstChunkUsesOtlpUnitAndCatalogUnitInsteadOfMetricNameSuffix() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MetricIngestResult.INSERTED);
        OtlpParserService parser = parser(objectMapper, metricIngestPort, successfulGuard(),
                mock(RedisMetricsService.class), mock(MetricsAggRepository.class));

        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[{
                  "name":"gen_ai.client.operation.time_to_first_chunk",
                  "unit":"s",
                  "histogram":{"aggregationTemporality":"AGGREGATION_TEMPORALITY_CUMULATIVE","dataPoints":[{
                    "attributes":[
                      {"key":"ai.metric.id","value":{"stringValue":"RUN-004"}},
                      {"key":"model","value":{"stringValue":"bank-model-v1"}}
                    ],
                    "startTimeUnixNano":"1787651940000000000",
                    "timeUnixNano":"1787652240000000000",
                    "count":"2","sum":0.5,
                    "bucketCounts":[0,1,1],"explicitBounds":[0.1,0.5]
                  }]}
                }]}]}]}
                """;

        parser.parseMetrics(objectMapper.readValue(json, OtlpMetricPayload.class));

        ArgumentCaptor<MetricObservation> captor = ArgumentCaptor.forClass(MetricObservation.class);
        verify(metricIngestPort).ingest(captor.capture());
        MetricObservation fact = captor.getValue();
        assertThat(fact.metricId()).isEqualTo("RUN-004");
        assertThat(fact.value()).isEqualTo(250.0);
        assertThat(fact.sum()).isEqualTo(500.0);
        assertThat(fact.explicitBounds()).containsExactly(100.0, 500.0);
    }

    @Test
    void llmFirstTokenLatencyAliasIngestsAsRun004() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MetricIngestResult.INSERTED);
        OtlpParserService parser = parser(objectMapper, metricIngestPort, successfulGuard(),
                mock(RedisMetricsService.class), mock(MetricsAggRepository.class));

        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[{
                  "name":"llm.first_token.latency",
                  "unit":"ms",
                  "histogram":{"aggregationTemporality":"AGGREGATION_TEMPORALITY_CUMULATIVE","dataPoints":[{
                    "attributes":[
                      {"key":"model","value":{"stringValue":"bank-model-v1"}}
                    ],
                    "startTimeUnixNano":"1787651940000000000",
                    "timeUnixNano":"1787652240000000000",
                    "count":"2","sum":800,
                    "bucketCounts":[0,1,1],"explicitBounds":[100,500]
                  }]}
                }]}]}]}
                """;

        parser.parseMetrics(objectMapper.readValue(json, OtlpMetricPayload.class));

        ArgumentCaptor<MetricObservation> captor = ArgumentCaptor.forClass(MetricObservation.class);
        verify(metricIngestPort).ingest(captor.capture());
        MetricObservation fact = captor.getValue();
        assertThat(fact.metricId()).isEqualTo("RUN-004");
        assertThat(fact.canonicalName()).isEqualTo("gen_ai.client.operation.time_to_first_chunk");
        assertThat(fact.value()).isEqualTo(400.0);
        assertThat(fact.sum()).isEqualTo(800.0);
        assertThat(fact.tags()).containsEntry("model", "bank-model-v1");
    }

    @Test
    void legacyLlmAliasesResolveToGovernedCatalogIdsAtOtlpBoundary() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MetricIngestResult.INSERTED);
        OtlpParserService parser = parser(objectMapper, metricIngestPort, successfulGuard(),
                mock(RedisMetricsService.class), mock(MetricsAggRepository.class));

        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[
                  {"name":"llm.operation.duration","unit":"ms","histogram":{
                    "aggregationTemporality":"AGGREGATION_TEMPORALITY_DELTA","dataPoints":[{
                      "attributes":[{"key":"model","value":{"stringValue":"bank-model-v1"}}],
                      "startTimeUnixNano":"1787651940000000000",
                      "timeUnixNano":"1787652240000000000","count":"1","sum":400,
                      "bucketCounts":[0,1],"explicitBounds":[500]
                    }]}},
                  {"name":"llm.token.input","unit":"{token}","sum":{
                    "aggregationTemporality":"AGGREGATION_TEMPORALITY_DELTA","dataPoints":[{
                      "attributes":[{"key":"model","value":{"stringValue":"bank-model-v1"}}],
                      "startTimeUnixNano":"1787651940000000000",
                      "timeUnixNano":"1787652240000000000","asInt":"12"}]}},
                  {"name":"llm.token.output","unit":"{token}","sum":{
                    "aggregationTemporality":"AGGREGATION_TEMPORALITY_DELTA","dataPoints":[{
                      "attributes":[{"key":"model","value":{"stringValue":"bank-model-v1"}}],
                      "startTimeUnixNano":"1787651940000000000",
                      "timeUnixNano":"1787652240000000000","asInt":"7"}]}}
                ]}]}]}
                """;

        assertThat(parser.parseMetrics(objectMapper.readValue(json, OtlpMetricPayload.class)))
                .isEqualTo(3);

        ArgumentCaptor<MetricObservation> captor = ArgumentCaptor.forClass(MetricObservation.class);
        verify(metricIngestPort, times(3)).ingest(captor.capture());
        List<MetricObservation> facts = captor.getAllValues();
        assertThat(facts).extracting(MetricObservation::metricId)
                .containsExactlyInAnyOrder("RUN-005", "RUN-011", "RUN-012");
        assertThat(facts).filteredOn(fact -> fact.metricId().equals("RUN-005"))
                .singleElement().satisfies(fact -> {
                    assertThat(fact.canonicalName()).isEqualTo("gen_ai.client.operation.duration");
                    assertThat(fact.value()).isEqualTo(400.0);
                });
        assertThat(facts).filteredOn(fact -> fact.metricId().equals("RUN-011"))
                .singleElement().satisfies(fact -> {
                    assertThat(fact.canonicalName()).isEqualTo("gen_ai.client.token.usage");
                    assertThat(fact.value()).isEqualTo(12.0);
                    assertThat(fact.tags()).containsEntry("gen_ai.token.type", "input");
                });
        assertThat(facts).filteredOn(fact -> fact.metricId().equals("RUN-012"))
                .singleElement().satisfies(fact -> {
                    assertThat(fact.canonicalName()).isEqualTo("gen_ai.client.token.usage");
                    assertThat(fact.value()).isEqualTo(7.0);
                    assertThat(fact.tags()).containsEntry("gen_ai.token.type", "output");
                });
    }

    @Test
    void micrometerMillisecondsTimerIsIngestedWithoutRescaling() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MetricIngestResult.INSERTED);
        OtlpParserService parser = parser(objectMapper, metricIngestPort, successfulGuard(),
                mock(RedisMetricsService.class), mock(MetricsAggRepository.class));

        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[{
                  "name":"ai.agent.turn.server.duration","unit":"milliseconds",
                  "histogram":{"aggregationTemporality":"AGGREGATION_TEMPORALITY_CUMULATIVE","dataPoints":[{
                    "attributes":[
                      {"key":"ai.metric.id","value":{"stringValue":"RUN-002"}},
                      {"key":"ai.metric.kind","value":{"stringValue":"timer"}},
                      {"key":"result","value":{"stringValue":"completed"}}
                    ],
                    "startTimeUnixNano":"1787651940000000000",
                    "timeUnixNano":"1787652240000000000",
                    "count":"1","sum":2033,
                    "bucketCounts":[0,0,1],"explicitBounds":[1000,5000]
                  }]}
                }]}]}]}
                """;

        parser.parseMetrics(objectMapper.readValue(json, OtlpMetricPayload.class));

        ArgumentCaptor<MetricObservation> captor = ArgumentCaptor.forClass(MetricObservation.class);
        verify(metricIngestPort).ingest(captor.capture());
        MetricObservation fact = captor.getValue();
        assertThat(fact.metricId()).isEqualTo("RUN-002");
        assertThat(fact.value()).isEqualTo(2033.0);
        assertThat(fact.sum()).isEqualTo(2033.0);
        assertThat(fact.explicitBounds()).containsExactly(1000.0, 5000.0);
    }

    @Test
    void emptyDeltaTimerDoesNotCreateAFalseFreshFact() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        RedisMetricsService redis = mock(RedisMetricsService.class);
        MetricsAggRepository legacyRepository = mock(MetricsAggRepository.class);
        OtlpParserService parser = parser(objectMapper, metricIngestPort, successfulGuard(),
                redis, legacyRepository);

        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[{
                  "name":"ai.agent.turn.server.duration","unit":"milliseconds",
                  "histogram":{"aggregationTemporality":"AGGREGATION_TEMPORALITY_DELTA","dataPoints":[{
                    "attributes":[
                      {"key":"ai.metric.id","value":{"stringValue":"RUN-002"}},
                      {"key":"ai.metric.kind","value":{"stringValue":"timer"}},
                      {"key":"result","value":{"stringValue":"completed"}}
                    ],
                    "startTimeUnixNano":"1787651940000000000",
                    "timeUnixNano":"1787652240000000000",
                    "count":"0","sum":0,
                    "bucketCounts":[0,0,0],"explicitBounds":[1000,5000]
                  }]}
                }]}]}]}
                """;

        assertThat(parser.parseMetrics(
                objectMapper.readValue(json, OtlpMetricPayload.class))).isEqualTo(1);

        verifyNoInteractions(metricIngestPort, redis);
        verify(legacyRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void ragHitRateHistogramIsPersistedAsAnInternalRawSampleForQlt011() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MetricIngestResult.INSERTED);
        OtlpParserService parser = parser(objectMapper, metricIngestPort, successfulGuard(),
                mock(RedisMetricsService.class), mock(MetricsAggRepository.class));

        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[{
                  "name":"deepflux.rag.retrieval.hit_rate","unit":"1",
                  "histogram":{"aggregationTemporality":"AGGREGATION_TEMPORALITY_DELTA","dataPoints":[{
                    "attributes":[{"key":"collection","value":{"stringValue":"demo-product-catalog-v1"}}],
                    "startTimeUnixNano":"1787651940000000000",
                    "timeUnixNano":"1787652060000000000",
                    "count":"2","sum":1.0,
                    "bucketCounts":[1,1],"explicitBounds":[0.5]
                  }]}
                }]}]}]}
                """;

        assertThat(parser.parseMetrics(objectMapper.readValue(json, OtlpMetricPayload.class)))
                .isEqualTo(1);

        ArgumentCaptor<MetricObservation> captor = ArgumentCaptor.forClass(MetricObservation.class);
        verify(metricIngestPort).ingest(captor.capture());
        MetricObservation fact = captor.getValue();
        assertThat(fact.metricId()).isEqualTo(RagHitRateProjection.RAW_METRIC_ID);
        assertThat(fact.canonicalName()).isEqualTo(RagHitRateProjection.RAW_CANONICAL_NAME);
        assertThat(fact.instrument()).isEqualTo(MetricInstrument.DISTRIBUTION_SUMMARY);
        assertThat(fact.temporality()).isEqualTo(MetricAggregationTemporality.DELTA);
        assertThat(fact.value()).isEqualTo(0.5);
        assertThat(fact.count()).isEqualTo(2.0);
        assertThat(fact.sum()).isEqualTo(1.0);
        assertThat(fact.tags()).containsEntry("collection", "demo-product-catalog-v1");
    }

    @Test
    void authoritativeFactFailurePropagatesSoCollectorCanRetry() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        RedisMetricsService redis = mock(RedisMetricsService.class);
        MetricsAggRepository legacyRepository = mock(MetricsAggRepository.class);
        doThrow(new IllegalStateException("database unavailable"))
                .when(metricIngestPort).ingest(org.mockito.ArgumentMatchers.any());
        MetricCompatibilityGuard compatibilityGuard = successfulGuard();
        OtlpParserService parser = parser(
                objectMapper, metricIngestPort, compatibilityGuard, redis, legacyRepository);

        assertThatThrownBy(() -> parser.parseMetrics(payload(objectMapper)))
                .isInstanceOf(MetricIngestException.class)
                .hasMessage("Authoritative metric fact write failed");
        verifyNoInteractions(redis);
        verify(legacyRepository, never()).save(org.mockito.ArgumentMatchers.any());
        verify(compatibilityGuard, never()).claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void alreadyClaimedCollectorBatchDoesNotRepeatLegacySideEffects() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MetricIngestResult.DUPLICATE);
        RedisMetricsService redis = mock(RedisMetricsService.class);
        MetricsAggRepository legacyRepository = mock(MetricsAggRepository.class);
        MetricCompatibilityGuard compatibilityGuard = mock(MetricCompatibilityGuard.class);
        when(compatibilityGuard.claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(false);

        OtlpParserService parser = parser(
                objectMapper, metricIngestPort, compatibilityGuard, redis, legacyRepository);

        assertThat(parser.parseMetrics(payload(objectMapper))).isEqualTo(1);
        verifyNoInteractions(redis);
        verify(legacyRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void mixedBatchDoesNotApplyUnknownLegacyPointBeforeLaterAuthoritativeFailure() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("database unavailable"))
                .thenReturn(MetricIngestResult.INSERTED);
        RedisMetricsService redis = mock(RedisMetricsService.class);
        MetricsAggRepository legacyRepository = mock(MetricsAggRepository.class);
        MetricCompatibilityGuard compatibilityGuard = successfulGuard();
        OtlpParserService parser = parser(
                objectMapper, metricIngestPort, compatibilityGuard, redis, legacyRepository);
        OtlpMetricPayload mixed = mixedPayload(objectMapper);

        assertThatThrownBy(() -> parser.parseMetrics(mixed))
                .isInstanceOf(MetricIngestException.class);
        verifyNoInteractions(redis);
        verify(legacyRepository, never()).save(org.mockito.ArgumentMatchers.any());
        verify(compatibilityGuard, never()).claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());

        assertThat(parser.parseMetrics(mixed)).isEqualTo(2);
        // cumulative 计数器改为 delta 感知：4 个窗口各调用一次 incrRequestCountDelta（而非旧 incrRequestCount +1）
        verify(redis, times(4)).incrRequestCountDelta(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyDouble(),
                org.mockito.ArgumentMatchers.any());
        verify(legacyRepository, times(2)).save(org.mockito.ArgumentMatchers.any());
        verify(compatibilityGuard, times(1)).claim(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void externalSourceMetricIsDroppedFromRealtimeFactsAndLegacyProjection() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        RedisMetricsService redis = mock(RedisMetricsService.class);
        MetricsAggRepository legacyRepository = mock(MetricsAggRepository.class);
        MetricCompatibilityGuard compatibilityGuard = successfulGuard();
        OtlpParserService parser = parser(
                objectMapper, metricIngestPort, compatibilityGuard, redis, legacyRepository);

        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[{
                  "name":"ai.agent.incident.recovery.duration","unit":"ms",
                  "histogram":{"aggregationTemporality":"AGGREGATION_TEMPORALITY_DELTA","dataPoints":[{
                    "attributes":[
                      {"key":"ai.metric.id","value":{"stringValue":"REL-011"}},
                      {"key":"service","value":{"stringValue":"mobile-agent"}}
                    ],
                    "startTimeUnixNano":"1787651940000000000",
                    "timeUnixNano":"1787652240000000000","count":"1","sum":500,
                    "bucketCounts":[0,1],"explicitBounds":[1000]
                  }]}
                }]}]}]}
                """;

        assertThat(parser.parseMetrics(
                objectMapper.readValue(json, OtlpMetricPayload.class))).isEqualTo(1);
        verifyNoInteractions(metricIngestPort, redis);
        verify(legacyRepository, never()).save(org.mockito.ArgumentMatchers.any());
        verify(compatibilityGuard).claim(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void externalSourceMetricCannotBypassCatalogByOmittingInternalMetricId() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        RedisMetricsService redis = mock(RedisMetricsService.class);
        MetricsAggRepository legacyRepository = mock(MetricsAggRepository.class);
        OtlpParserService parser = parser(
                objectMapper, metricIngestPort, successfulGuard(), redis, legacyRepository);

        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[{
                  "name":"ai.agent.incident.recovery.duration","unit":"ms",
                  "histogram":{"aggregationTemporality":"AGGREGATION_TEMPORALITY_DELTA","dataPoints":[{
                    "attributes":[
                      {"key":"service","value":{"stringValue":"mobile-agent"}}
                    ],
                    "startTimeUnixNano":"1787651940000000000",
                    "timeUnixNano":"1787652240000000000","count":"1","sum":500,
                    "bucketCounts":[0,1],"explicitBounds":[1000]
                  }]}
                }]}]}]}
                """;

        assertThat(parser.parseMetrics(
                objectMapper.readValue(json, OtlpMetricPayload.class))).isEqualTo(1);
        verifyNoInteractions(metricIngestPort, redis);
        verify(legacyRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    private static OtlpParserService parser(
            ObjectMapper objectMapper,
            MetricIngestPort metricIngestPort,
            MetricCompatibilityGuard compatibilityGuard,
            RedisMetricsService redis,
            MetricsAggRepository legacyRepository) {
        return new OtlpParserService(
                redis,
                legacyRepository,
                mock(SpanRepository.class),
                mock(LogRepository.class),
                objectMapper,
                metricIngestPort,
                new BackendMetricCatalog(),
                compatibilityGuard,
                true,
                com.observability.support.RegisteredOtlpFixture.resolver("mobile-ai-bank-agent"), null,
                new com.observability.metrics.catalog.SemanticMappingRepository(new BackendMetricCatalog()),
                com.observability.metrics.MetricRejectionLedger.memoryOnly(), new com.observability.ingest.IngestMaskingPolicy(), false);
    }

    private static MetricCompatibilityGuard successfulGuard() {
        MetricCompatibilityGuard guard = mock(MetricCompatibilityGuard.class);
        when(guard.claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
        return guard;
    }

    private static OtlpMetricPayload mixedPayload(ObjectMapper objectMapper) throws Exception {
        String json = """
                {"resourceMetrics":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}]},"scopeMetrics":[{"metrics":[
                  {"name":"legacy.request.count","unit":"1","sum":{
                    "aggregationTemporality":"AGGREGATION_TEMPORALITY_CUMULATIVE",
                    "dataPoints":[{"startTimeUnixNano":"1787651940000000000",
                      "timeUnixNano":"1787652240000000000","asInt":"7"}]}},
                  {"name":"gen_ai.client.operation.duration","unit":"s","histogram":{
                    "aggregationTemporality":"AGGREGATION_TEMPORALITY_CUMULATIVE","dataPoints":[{
                      "attributes":[
                        {"key":"ai.metric.id","value":{"stringValue":"RUN-005"}},
                        {"key":"model","value":{"stringValue":"bank-model-v1"}}
                      ],
                      "startTimeUnixNano":"1787651940000000000",
                      "timeUnixNano":"1787652240000000000","count":"2","sum":1.0,
                      "bucketCounts":[0,1,1],"explicitBounds":[0.1,0.5]
                    }]}}
                ]}]}]}
                """;
        return objectMapper.readValue(json, OtlpMetricPayload.class);
    }

    private static OtlpMetricPayload payload(ObjectMapper objectMapper) throws Exception {
        String json = """
                {
                  "resourceMetrics": [{
                    "resource": {"attributes": [
                      {"key": "service.name", "value": {"stringValue": "mobile-ai-bank-agent"}}
                    ]},
                    "scopeMetrics": [{"metrics": [{
                      "name": "gen_ai.client.operation.duration",
                      "unit": "s",
                      "histogram": {"aggregationTemporality": "AGGREGATION_TEMPORALITY_CUMULATIVE", "dataPoints": [{
                        "attributes": [
                          {"key": "ai.metric.id", "value": {"stringValue": "RUN-005"}},
                          {"key": "model", "value": {"stringValue": "bank-model-v1"}},
                          {"key": "session.id", "value": {"stringValue": "must-be-dropped"}}
                        ],
                        "startTimeUnixNano": "1787651940000000000",
                        "timeUnixNano": "1787652240000000000",
                        "count": "4",
                        "sum": 2.0,
                        "bucketCounts": [0, 1, 2, 1],
                        "explicitBounds": [0.1, 0.5, 1.0]
                      }]}
                    }]}]
                  }]
                }
                """;
        return objectMapper.readValue(json, OtlpMetricPayload.class);
    }
}
