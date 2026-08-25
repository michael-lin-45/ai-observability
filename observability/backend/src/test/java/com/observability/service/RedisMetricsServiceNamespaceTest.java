package com.observability.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisMetricsServiceNamespaceTest {

    @Test
    @SuppressWarnings("unchecked")
    void legacyHotMetricsUseTheConfiguredVersionedNamespace() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        RedisMetricsService service = new RedisMetricsService(redis, "workbuddy:obs:v1:test:");

        service.incrRequestCount("1m");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(values).increment(key.capture());
        assertThat(key.getValue()).isEqualTo("workbuddy:obs:v1:test:metrics:request_count:1m");
    }
}
