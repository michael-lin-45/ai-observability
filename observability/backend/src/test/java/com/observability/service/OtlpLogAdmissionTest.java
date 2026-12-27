package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.model.LogEntity;
import com.observability.openjiuwen.NormalizedOtlpIngest;
import com.observability.openjiuwen.ObservationIdentityQuarantine;
import com.observability.openjiuwen.OpenJiuwenCompatibilityRegistry;
import com.observability.openjiuwen.OpenJiuwenEnvelopeNormalizer;
import com.observability.openjiuwen.OtlpProtobufDecoder;
import com.observability.openjiuwen.OtlpProtobufIngest;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.logs.v1.LogRecord;
import io.opentelemetry.proto.logs.v1.ResourceLogs;
import io.opentelemetry.proto.logs.v1.ScopeLogs;
import io.opentelemetry.proto.resource.v1.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OtlpLogAdmissionTest {
    private static final long EVENT = 1756200000123456789L;
    private final ObjectMapper mapper = new ObjectMapper();
    private final LogRepository logs = mock(LogRepository.class);
    private final RedisMetricsService recent = mock(RedisMetricsService.class);
    private final MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
    private final IngestMaskingPolicy masking = spy(new IngestMaskingPolicy());
    private NormalizedOtlpIngest normalized;

    @BeforeEach
    void setUp() {
        var directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(
                new RegisteredSystem("sample", "legacy-default-v1", Set.of("source"), "demo", "ACTIVE")));
        var catalog = new BackendMetricCatalog();
        var profiles = new SemanticMappingRepository(catalog);
        var parser = new OtlpParserService(recent, mock(MetricsAggRepository.class), mock(SpanRepository.class),
                logs, mapper, mock(MetricIngestPort.class), catalog, mock(MetricCompatibilityGuard.class), false,
                new SystemResolver(directory), directory, profiles, ledger, masking, false);
        var normalizer = new OpenJiuwenEnvelopeNormalizer(mapper, directory,
                new OpenJiuwenCompatibilityRegistry(profiles), mock(ObservationIdentityQuarantine.class), ledger);
        normalized = new NormalizedOtlpIngest(normalizer, mapper, parser, ledger);
    }

    private Map<String, Object> json(String records) throws Exception {
        return normalized.ingest("logs", mapper.readTree("""
                {"resourceLogs":[{"resource":{"attributes":[{"key":"service.name","value":{"stringValue":"source"}}]},
                "scopeLogs":[{"logRecords":[%s]}]}]}
                """.formatted(records)));
    }

    private long protobuf(LogRecord... records) throws Exception {
        var resource = Resource.newBuilder().addAttributes(KeyValue.newBuilder().setKey("service.name")
                .setValue(AnyValue.newBuilder().setStringValue("source")));
        byte[] wire = ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder()
                .setResource(resource).addScopeLogs(ScopeLogs.newBuilder().addAllLogRecords(List.of(records))))
                .build().toByteArray();
        var result = new OtlpProtobufIngest(new OtlpProtobufDecoder(mapper), normalized, ledger).ingest("logs", wire);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        return ExportLogsServiceResponse.parseFrom(result.getBody()).getPartialSuccess().getRejectedLogRecords();
    }

    @Test
    void jsonMissingAndObservedOnlyCannotManufactureAnEvent() throws Exception {
        assertThat(json("""
                {},{"observedTimeUnixNano":"1756200000123456789"},{"timeUnixNano":0}
                """)).isEqualTo(Map.of("parsed", 0L, "quarantined", 0L));
        verifyNoInteractions(logs, recent);
        assertThat(ledger.pendingCount("sample", "logs", "LOG_EVENT_TIME_MISSING")).isEqualTo(3);
    }

    @Test
    void protobufZeroAndObservedOnlyAreRejectedWithoutWritingOrPublishing() throws Exception {
        assertThat(protobuf(LogRecord.getDefaultInstance(), LogRecord.newBuilder()
                .setObservedTimeUnixNano(EVENT).build())).isEqualTo(2);
        verifyNoInteractions(logs, recent);
        assertThat(ledger.pendingCount("sample", "logs", "LOG_EVENT_TIME_MISSING")).isEqualTo(2);
    }

    @Test
    void jsonMalformedTimesAreIsolatedAndDoNotChangeQuarantineMeaning() throws Exception {
        var outcome = json("""
                {"timeUnixNano":"-1"},{"timeUnixNano":"broken","observedTimeUnixNano":"1"},
                {"timeUnixNano":"9223372036854775808"},{"timeUnixNano":"+1"},{"timeUnixNano":1.25},
                {"timeUnixNano":"1","observedTimeUnixNano":"bad"},{"timeUnixNano":1756200000123456789}
                """);
        assertThat(outcome).isEqualTo(Map.of("parsed", 1L, "quarantined", 0L));
        assertThat(ledger.pendingCount("sample", "logs", "LOG_EVENT_TIME_INVALID")).isEqualTo(5);
        assertThat(ledger.pendingCount("sample", "logs", "LOG_OBSERVED_TIME_INVALID")).isOne();
        assertStored(1);
    }

    @Test
    void protobufOutOfRangeDoesNotDisplaceEqualUnkeyedPeers() throws Exception {
        LogRecord valid = LogRecord.newBuilder().setTimeUnixNano(EVENT).setObservedTimeUnixNano(EVENT + 1).build();
        assertThat(protobuf(valid, valid.toBuilder().setTimeUnixNano(Long.MIN_VALUE).build(),
                valid.toBuilder().setObservedTimeUnixNano(-1L).build(), valid)).isEqualTo(2);
        assertThat(ledger.pendingCount("sample", "logs", "LOG_EVENT_TIME_INVALID")).isOne();
        assertThat(ledger.pendingCount("sample", "logs", "LOG_OBSERVED_TIME_INVALID")).isOne();
        assertStored(2);
    }

    @Test
    void legalUnkeyedEventsRemainDistinctAcrossEncodings() throws Exception {
        String event = """
                {"timeUnixNano":"1756200000123456789","body":{"stringValue":"same"}}
                """;
        assertThat(json(event + "," + event)).isEqualTo(Map.of("parsed", 2L, "quarantined", 0L));
        assertThat(protobuf(LogRecord.newBuilder().setTimeUnixNano(EVENT)
                .setBody(AnyValue.newBuilder().setStringValue("same")).build())).isZero();
        assertStored(3);
    }

    private void assertStored(int count) {
        var rows = ArgumentCaptor.forClass(LogEntity.class);
        verify(logs, times(count)).save(rows.capture());
        assertThat(rows.getAllValues()).extracting(LogEntity::getTimestamp)
                .containsOnly(Instant.ofEpochMilli(1756200000123L));
        verify(recent, times(count)).pushRecentLog(anyString());
    }

    @Test
    void parsingWriteAndPostSaveFailuresAreNotOneRejection() throws Exception {
        doThrow(new IllegalArgumentException()).when(masking).maskText("invalid");
        when(logs.save(any(LogEntity.class))).thenThrow(new IllegalStateException()).thenAnswer(i -> i.getArgument(0));
        doThrow(new IllegalStateException()).when(recent).pushRecentLog(anyString());
        assertThat(json("""
                {"timeUnixNano":"1","body":{"stringValue":"invalid"}},
                {"timeUnixNano":"2"},{"timeUnixNano":"3"}
                """)).isEqualTo(Map.of("parsed", 1L, "quarantined", 0L));
        verify(logs, times(2)).save(any(LogEntity.class));
        verify(recent).pushRecentLog(anyString());
        assertThat(ledger.pendingCount("sample", "logs", "LOG_PARSE_FAILED")).isOne();
        assertThat(ledger.pendingCount("sample", "logs", "LOG_WRITE_FAILED")).isOne();
    }
}
