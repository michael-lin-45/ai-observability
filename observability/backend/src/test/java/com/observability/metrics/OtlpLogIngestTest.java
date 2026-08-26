package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
    void oversizedAttributesArePersistedNotRejected() {
        LogRepository logRepository = mock(LogRepository.class);
        OtlpParserService parser = newParser(logRepository);

        // 模拟真实异常日志：exception.type + 超长堆栈
        OtlpLogPayload payload = logPayload("ERROR", "java.sql.SQLTransientConnectionException: timeout\n"
                + "at com.example.Service.longStackTraceLine(".repeat(500) + ")");

        assertThat(parser.parseLogs(payload)).isEqualTo(1);

        ArgumentCaptor<LogEntity> captor = ArgumentCaptor.forClass(LogEntity.class);
        verify(logRepository, times(1)).save(captor.capture());
        LogEntity saved = captor.getValue();
        // 截断上限 8192 + 截断标记，远小于原始长度且不会再触发 22001
        assertThat(saved.getAttributes().length()).isLessThanOrEqualTo(8192 + 32);
        assertThat(saved.getAttributes()).contains("__truncated__");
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
                guard);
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
        resourceLog.setScopeLogs(java.util.List.of(scopeLog));

        OtlpLogPayload payload = new OtlpLogPayload();
        payload.setResourceLogs(java.util.List.of(resourceLog));
        return payload;
    }
}
