package com.observability.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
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

    @Test
    @SuppressWarnings("unchecked")
    void recentLogEnqueueReturnsWhileRedisWriteIsBlocked() throws InterruptedException {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ListOperations<String, String> logs = mock(ListOperations.class);
        when(redis.opsForList()).thenReturn(logs);
        String key = "workbuddy:obs:v1:test:logs:recent";
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        when(logs.leftPush(key, "masked log")).thenAnswer(invocation -> {
            started.countDown();
            resume.await();
            return 1L;
        });
        RedisMetricsService service = new RedisMetricsService(redis, "workbuddy:obs:v1:test:");
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> service.pushRecentLog("masked log"));
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            resume.countDown();
            verify(logs, timeout(2000)).trim(key, 0, 999);
        } finally {
            resume.countDown();
            service.stopRecentLogWriter();
        }
    }
}
