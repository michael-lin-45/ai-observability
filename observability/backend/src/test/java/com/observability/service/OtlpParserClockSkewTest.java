package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OtlpParserClockSkewTest {

    @Test
    void negativeDurationIsLedgeredAndNotRepairedFromItsChildEnvelope() throws Exception {
        SpanRepository spans = mock(SpanRepository.class);
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        ArgumentCaptor<com.observability.model.SpanEntity> saved =
                ArgumentCaptor.forClass(com.observability.model.SpanEntity.class);
        prepareRepository(spans, saved);
        OtlpTracePayload payload = payload("""
                {"traceId":"negative-trace","spanId":"root","name":"root","startTimeUnixNano":"2000000000","endTimeUnixNano":"1000000000"},
                {"traceId":"negative-trace","spanId":"child","parentSpanId":"root","name":"child","startTimeUnixNano":"2100000000","endTimeUnixNano":"2200000000"}
                """);

        assertThat(parser(spans, ledger).parseTraces(payload)).isEqualTo(2);

        verify(spans, times(2)).save(saved.capture());
        com.observability.model.SpanEntity root = saved.getAllValues().stream()
                .filter(span -> "root".equals(span.getSpanId())).findFirst().orElseThrow();
        assertThat(root.getStartTime().toEpochMilli()).isEqualTo(2000);
        assertThat(root.getEndTime().toEpochMilli()).isEqualTo(1000);
        assertThat(root.getDurationMs()).isEqualTo(-1000);
        assertThat(root.getClockSkewReason()).contains("CLOCK_SKEW_NEGATIVE_DURATION");
        assertThat(ledger.pendingCount("test-system", "root", "CLOCK_SKEW_NEGATIVE_DURATION")).isEqualTo(1);
    }

    @Test
    void childOutsideParentIntervalIsLedgeredWithoutRewritingEitherWindow() throws Exception {
        SpanRepository spans = mock(SpanRepository.class);
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        ArgumentCaptor<com.observability.model.SpanEntity> saved =
                ArgumentCaptor.forClass(com.observability.model.SpanEntity.class);
        prepareRepository(spans, saved);
        OtlpTracePayload payload = payload("""
                {"traceId":"ordered-trace","spanId":"parent","name":"parent","startTimeUnixNano":"1000000000","endTimeUnixNano":"2000000000"},
                {"traceId":"ordered-trace","spanId":"child","parentSpanId":"parent","name":"child","startTimeUnixNano":"1500000000","endTimeUnixNano":"2500000000"}
                """);

        assertThat(parser(spans, ledger).parseTraces(payload)).isEqualTo(2);

        verify(spans, times(2)).save(saved.capture());
        com.observability.model.SpanEntity parent = saved.getAllValues().stream()
                .filter(span -> "parent".equals(span.getSpanId())).findFirst().orElseThrow();
        com.observability.model.SpanEntity child = saved.getAllValues().stream()
                .filter(span -> "child".equals(span.getSpanId())).findFirst().orElseThrow();
        assertThat(parent.getStartTime().toEpochMilli()).isEqualTo(1000);
        assertThat(parent.getEndTime().toEpochMilli()).isEqualTo(2000);
        assertThat(parent.getClockSkewReason()).contains("CLOCK_SKEW_OUT_OF_ORDER");
        assertThat(child.getStartTime().toEpochMilli()).isEqualTo(1500);
        assertThat(child.getEndTime().toEpochMilli()).isEqualTo(2500);
        assertThat(child.getClockSkewReason()).contains("CLOCK_SKEW_OUT_OF_ORDER");
        assertThat(ledger.pendingCount("test-system", "child", "CLOCK_SKEW_OUT_OF_ORDER")).isEqualTo(1);
    }

    @Test
    void childWithinSmallParentToleranceIsNotFlaggedAsClockSkew() throws Exception {
        SpanRepository spans = mock(SpanRepository.class);
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        ArgumentCaptor<com.observability.model.SpanEntity> saved =
                ArgumentCaptor.forClass(com.observability.model.SpanEntity.class);
        prepareRepository(spans, saved);
        OtlpTracePayload payload = payload("""
                {"traceId":"jitter-trace","spanId":"parent","name":"parent","startTimeUnixNano":"1000000000","endTimeUnixNano":"2000000000"},
                {"traceId":"jitter-trace","spanId":"child","parentSpanId":"parent","name":"child","startTimeUnixNano":"990000000","endTimeUnixNano":"2015000000"}
                """);

        assertThat(parser(spans, ledger).parseTraces(payload)).isEqualTo(2);

        verify(spans, times(2)).save(saved.capture());
        com.observability.model.SpanEntity parent = saved.getAllValues().stream()
                .filter(span -> "parent".equals(span.getSpanId())).findFirst().orElseThrow();
        com.observability.model.SpanEntity child = saved.getAllValues().stream()
                .filter(span -> "child".equals(span.getSpanId())).findFirst().orElseThrow();
        assertThat(parent.getClockSkewReason()).isNull();
        assertThat(child.getClockSkewReason()).isNull();
        assertThat(ledger.pendingCount("test-system", "child", "CLOCK_SKEW_OUT_OF_ORDER")).isZero();
    }

    private static void prepareRepository(
            SpanRepository repository,
            ArgumentCaptor<com.observability.model.SpanEntity> saved) {
        when(repository.existsByTraceIdAndSpanId(anyString(), anyString())).thenReturn(false);
        when(repository.findDistinctSystemKeysByTraceId(anyString())).thenReturn(List.of("test-system"));
        when(repository.save(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static OtlpParserService parser(SpanRepository spans, MetricRejectionLedger ledger) {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SystemDirectory directory = new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return List.of(new RegisteredSystem(
                        "test-system", "legacy-default-v1", Set.of("skew-agent"), "test", "ACTIVE"));
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return Optional.empty();
            }
        };
        return new OtlpParserService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                spans,
                mock(LogRepository.class),
                new ObjectMapper(),
                mock(MetricIngestPort.class),
                catalog,
                mock(MetricCompatibilityGuard.class),
                false,
                new SystemResolver(directory),
                directory,
                new SemanticMappingRepository(catalog),
                ledger,
                new IngestMaskingPolicy(),
                false);
    }

    private static OtlpTracePayload payload(String spans) throws Exception {
        String json = """
                {"resourceSpans":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"skew-agent"}}]},
                  "scopeSpans":[{"spans":[%s]}]}]}
                """.formatted(spans);
        return new ObjectMapper().readValue(json, OtlpTracePayload.class);
    }
}
