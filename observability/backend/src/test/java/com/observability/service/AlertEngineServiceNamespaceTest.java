package com.observability.service;

import com.observability.model.AlertRule;
import com.observability.redis.ObservabilityRedisKeys;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.mockito.Mockito.mock;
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
                .ruleName("request spike")
                .metricName("request_count")
                .threshold(1.0)
                .operator(">")
                .severity("WARNING")
                .enabled(true)
                .build();
        when(rules.findByEnabledTrue()).thenReturn(List.of(rule));
        when(metrics.getRequestCount("6h")).thenReturn(10L);
        when(redis.hasKey("workbuddy:obs:v1:blue:alerts:suppress:7")).thenReturn(false);
        when(redis.opsForValue()).thenReturn(values);
        AlertEngineService engine = new AlertEngineService(
                rules, events, notifier, redis, metrics,
                new ObservabilityRedisKeys("workbuddy:obs:v1:blue"));

        engine.evaluateRules();

        verify(redis).hasKey("workbuddy:obs:v1:blue:alerts:suppress:7");
        verify(values).set(
                "workbuddy:obs:v1:blue:alerts:suppress:7", "1", 300L, TimeUnit.SECONDS);
    }
}
