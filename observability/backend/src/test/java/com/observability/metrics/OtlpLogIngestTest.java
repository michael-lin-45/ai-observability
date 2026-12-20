package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * OTLP 日志摄入测试：attributes 超长截断。
 *
 * 背景：logs.attributes 原为 VARCHAR(1024)，异常日志 attributes JSON
 * （含 exception.stacktrace）常超限被 H2 以 22001 拒写（DataIntegrityViolationException）。
 * 列已扩为 TEXT，同时在写入侧做 8KB 防御性截断。
 */
class OtlpLogIngestTest {

    @Test
    void oversizedAttributesArePersistedAsBoundedValidJson() throws Exception {
        LogRepository logRepository = mock(LogRepository.class);
        OtlpParserService parser = newParser(logRepository);

        // 模拟真实异常日志：exception.type + 超长堆栈
        OtlpLogPayload payload = logPayload("ERROR", "java.sql.SQLTransientConnectionException: timeout\n"
                + "at com.example.Service.longStackTraceLine(".repeat(500) + ")");

        assertThat(parser.parseLogs(payload)).isEqualTo(1);

        ArgumentCaptor<LogEntity> captor = ArgumentCaptor.forClass(LogEntity.class);
        verify(logRepository, times(1)).save(captor.capture());
        LogEntity saved = captor.getValue();
        assertThat(saved.getAttributes().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(8192);
        var parsed = new ObjectMapper().readTree(saved.getAttributes());
        assertThat(parsed.isObject()).isTrue();
        assertThat(parsed.path("__truncated__").asBoolean()).isTrue();
        assertThat(parsed.path("exception.type").asText()).isNotBlank();
        assertThat(saved.getLevel()).isEqualTo("ERROR");
    }

    @Test
    void shortAttributesAreStoredAsIs() {
        LogRepository logRepository = mock(LogRepository.class);
        OtlpParserService parser = newParser(logRepository);

        OtlpLogPayload payload = logPayload("INFO", "normal-value");

        assertThat(parser.parseLogs(payload)).isEqualTo(1);

        ArgumentCaptor<LogEntity> captor = ArgumentCaptor.forClass(LogEntity.class);
        verify(logRepository, times(1)).save(captor.capture());
        assertThat(captor.getValue().getAttributes())
                .isEqualTo("{\"exception.type\":\"normal-value\"}");
    }

    @Test
    void logRecordSystemCodeOverridesResourceServiceName() {
        LogRepository logRepository = mock(LogRepository.class);
        OtlpLogPayload payload = logPayload("INFO", "audit event");
        OtlpLogPayload.ResourceLog resourceLog = payload.getResourceLogs().get(0);
        resourceLog.setResource(resourceWithServiceName("obs-probe-agent"));
        OtlpLogPayload.LogRecord record = resourceLog.getScopeLogs().get(0).getLogRecords().get(0);
        record.setAttributes(List.of(stringAttribute("system_code", "ICBC-MBANK")));
        ArgumentCaptor<LogEntity> saved = ArgumentCaptor.forClass(LogEntity.class);

        assertThat(newIdentityParser(logRepository, MetricRejectionLedger.memoryOnly())
                .parseLogs(payload)).isEqualTo(1);

        verify(logRepository).save(saved.capture());
        assertThat(saved.getValue().getSystemKey()).isEqualTo("icbc");
    }

    @Test
    void unknownLogRecordSystemCodeDoesNotFallbackToResourceServiceName() {
        LogRepository logRepository = mock(LogRepository.class);
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        OtlpLogPayload payload = logPayload("INFO", "audit event");
        OtlpLogPayload.ResourceLog resourceLog = payload.getResourceLogs().get(0);
        resourceLog.setResource(resourceWithServiceName("obs-probe-agent"));
        resourceLog.getScopeLogs().get(0).getLogRecords().get(0)
                .setAttributes(List.of(stringAttribute("system_code", "NOT-REGISTERED")));
        assertThat(newIdentityParser(logRepository, ledger).parseLogs(payload)).isZero();
        org.mockito.Mockito.verifyNoInteractions(logRepository);
        assertThat(ledger.pendingCount(SystemResolution.UNKNOWN, "obs-probe-agent", "UNREGISTERED_SYSTEM"))
                .isEqualTo(1);
    }

    private OtlpParserService newParser(LogRepository logRepository) {
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        org.mockito.Mockito.when(metricIngestPort.ingest(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MetricIngestResult.INSERTED);
        MetricCompatibilityGuard guard = mock(MetricCompatibilityGuard.class);
        org.mockito.Mockito.when(guard.claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
        return new OtlpParserService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(SpanRepository.class),
                logRepository,
                new ObjectMapper(),
                metricIngestPort,
                new BackendMetricCatalog(),
                guard,
                false,
                com.observability.support.RegisteredOtlpFixture.resolver("obs-probe-agent"), null,
                new com.observability.metrics.catalog.SemanticMappingRepository(new BackendMetricCatalog()),
                com.observability.metrics.MetricRejectionLedger.memoryOnly(), new com.observability.ingest.IngestMaskingPolicy(), false);
    }

    private OtlpParserService newIdentityParser(LogRepository logRepository, MetricRejectionLedger ledger) {
        MetricIngestPort metricIngestPort = mock(MetricIngestPort.class);
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SystemDirectory directory = new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return List.of(
                        new RegisteredSystem("legacy", "legacy-profile", Set.of("obs-probe-agent"),
                                "demo", "ACTIVE", null),
                        new RegisteredSystem("icbc", "icbc-profile", Set.of("icbc-agent"),
                                "prod", "ACTIVE", "ICBC-MBANK"));
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return Optional.empty();
            }
        };
        return new OtlpParserService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(SpanRepository.class),
                logRepository,
                new ObjectMapper(),
                metricIngestPort,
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

    private OtlpMetricPayload.Resource resourceWithServiceName(String serviceName) {
        OtlpMetricPayload.Resource resource = new OtlpMetricPayload.Resource();
        resource.setAttributes(List.of(stringAttribute("service.name", serviceName)));
        return resource;
    }

    private OtlpMetricPayload.Attribute stringAttribute(String key, String value) {
        OtlpMetricPayload.Attribute attribute = new OtlpMetricPayload.Attribute();
        attribute.setKey(key);
        OtlpMetricPayload.Value attributeValue = new OtlpMetricPayload.Value();
        attributeValue.setStringValue(value);
        attribute.setValue(attributeValue);
        return attribute;
    }

    private OtlpLogPayload logPayload(String severity, String stackTrace) {
        OtlpMetricPayload.Attribute attr = new OtlpMetricPayload.Attribute();
        attr.setKey("exception.type");
        OtlpMetricPayload.Value value = new OtlpMetricPayload.Value();
        value.setStringValue(stackTrace);
        attr.setValue(value);

        OtlpLogPayload.LogRecord record = new OtlpLogPayload.LogRecord();
        record.setSeverityText(severity);
        record.setTimeUnixNano("1756200000000000000");
        OtlpLogPayload.LogBody body = new OtlpLogPayload.LogBody();
        body.setStringValue("test message");
        record.setBody(body);
        record.setAttributes(java.util.List.of(attr));

        OtlpLogPayload.ScopeLog scopeLog = new OtlpLogPayload.ScopeLog();
        scopeLog.setLogRecords(java.util.List.of(record));

        OtlpLogPayload.ResourceLog resourceLog = new OtlpLogPayload.ResourceLog();
        resourceLog.setResource(resourceWithServiceName("obs-probe-agent"));
        resourceLog.setScopeLogs(java.util.List.of(scopeLog));

        OtlpLogPayload payload = new OtlpLogPayload();
        payload.setResourceLogs(java.util.List.of(resourceLog));
        return payload;
    }
}
