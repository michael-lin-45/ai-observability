package com.observability.service;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.model.AlertRule;
import com.observability.redis.ObservabilityRedisKeys;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.AlertRuleSystemStateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AlertEngineServiceNamespaceTest {

    @Test
    @SuppressWarnings("unchecked")
    void alertSuppressionUsesTheSharedEnvironmentNamespace() {
        AlertRuleRepository rules = mock(AlertRuleRepository.class);
        AlertEventRepository events = mock(AlertEventRepository.class);
        AlertNotifyService notifier = mock(AlertNotifyService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        RedisMetricsService metrics = mock(RedisMetricsService.class);
        AlertRule rule = AlertRule.builder()
                .id(7L)
                .ruleName("first visible content")
                .metricName("latency_p95")
                .metricId("RUN-003")
                .severity("WARNING")
                .enabled(true)
                .window("5m")
                .durationSeconds(0)
                .notifyChannels("log-only")
                .dataSourceStatus("AVAILABLE")
                .version(1)
                .build();
        when(rules.findByEnabledTrue()).thenReturn(List.of(rule));
        when(rules.findEnabledForEvaluation(7L)).thenReturn(Optional.of(rule));
        when(metrics.getLatencyStats("6h")).thenReturn(Map.of("p95", 2000.0));
        when(events.findByRuleIdAndStatusInOrderByTriggeredAtDesc(any(), any())).thenReturn(List.of());
        when(events.existsByFingerprint(any())).thenReturn(false);
        when(events.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(events.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(redis.hasKey("workbuddy:obs:v1:blue:alerts:suppress:7")).thenReturn(false);
        when(redis.opsForValue()).thenReturn(values);
        MetricThresholdEvaluator evaluator = mock(MetricThresholdEvaluator.class);
        when(evaluator.from(any())).thenReturn(MetricThresholdEvaluator.Target.activeHighBad(800, 1500));
        AlertEngineService engine = new AlertEngineService(
                rules, events, mock(AlertRuleSystemStateRepository.class), notifier, redis, metrics,
                new ObservabilityRedisKeys("workbuddy:obs:v1:blue"),
                new BackendMetricCatalog(),
                evaluator);

        engine.evaluateRules();

        verify(redis).hasKey("workbuddy:obs:v1:blue:alerts:suppress:7");
        verify(values).set(
                "workbuddy:obs:v1:blue:alerts:suppress:7", "1", 300L, TimeUnit.SECONDS);
    }

    @Test
    void metricWithoutWorkbookSloSkipsEvaluation() {
        AlertRuleRepository rules = mock(AlertRuleRepository.class);
        AlertEventRepository events = mock(AlertEventRepository.class);
        AlertNotifyService notifier = mock(AlertNotifyService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisMetricsService metrics = mock(RedisMetricsService.class);
        // BUS-009 has no workbook SLO pair, so the engine must stay out of the evaluation path.
        AlertRule rule = AlertRule.builder()
                .id(7L)
                .ruleName("first visible content")
                .metricName("latency_p95")
                .metricId("BUS-009")
                .severity("WARNING")
                .enabled(true)
                .window("5m")
                .durationSeconds(0)
                .notifyChannels("log-only")
                .dataSourceStatus("AVAILABLE")
                .version(1)
                .build();
        when(rules.findByEnabledTrue()).thenReturn(List.of(rule));
        when(rules.findEnabledForEvaluation(7L)).thenReturn(Optional.of(rule));
        AlertEngineService engine = new AlertEngineService(
                rules, events, mock(AlertRuleSystemStateRepository.class), notifier, redis, metrics,
                new ObservabilityRedisKeys("workbuddy:obs:v1:blue"),
                new BackendMetricCatalog(),
                new MetricThresholdEvaluator());

        engine.evaluateRules();

        verify(redis, never()).hasKey(any());
        verify(rules).save(rule);
        org.assertj.core.api.Assertions.assertThat(rule.getDataSourceStatus()).isEqualTo("SLO_INACTIVE");
    }
}
