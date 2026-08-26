package com.observability.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 时延/TTFT 分位数 Hash 写入序列化测试。
 *
 * 背景：StringRedisTemplate 的 Hash 值序列化器为 StringRedisSerializer，
 * 写入 Double 会在序列化时抛 ClassCastException（被 safeOp 吞掉），
 * 导致 latency:stats / ttft:stats Hash 恒为空，读取侧永远走 ZSET/H2 兜底。
 */
class RedisMetricsServicePercentilesHashTest {

    private static final String NAMESPACE = "workbuddy:obs:v1:test:";
    private static final String LATENCY_KEY = NAMESPACE + "metrics:latency:stats:1m";
    private static final String TTFT_KEY = NAMESPACE + "metrics:ttft:stats:1m";

    private StringRedisTemplate redis;
    private HashOperations<String, Object, Object> hashOps;
    private RedisMetricsService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        hashOps = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn(hashOps);
        service = new RedisMetricsService(redis, NAMESPACE);
    }

    @Test
    void latencyPercentilesAreWrittenAsStringMap() {
        service.setLatencyPercentiles("1m", 120.5, 350.25, 200.0);

        // 值必须是 String：Double 值会被 StringRedisSerializer 抛 ClassCastException
        verify(hashOps).putAll(eq(LATENCY_KEY), eq(Map.of(
                "p50", "120.5", "p95", "350.25", "avg", "200.0")));
        verify(redis).expire(eq(LATENCY_KEY), anyLong(), eq(TimeUnit.SECONDS));
    }

    @Test
    void ttftPercentilesAreWrittenAsStringMap() {
        service.setTTFTPercentiles(300.0, 800.0, 1500.5);

        verify(hashOps).putAll(eq(TTFT_KEY), eq(Map.of(
                "p50", "300.0", "p95", "800.0", "p99", "1500.5")));
        verify(redis).expire(eq(TTFT_KEY), anyLong(), eq(TimeUnit.SECONDS));
    }

    @Test
    void latencyStatsReadParsesStringHashEntries() {
        when(hashOps.entries(LATENCY_KEY)).thenReturn(Map.of(
                "p50", "120.5", "p95", "350.25", "avg", "200.0"));

        Map<String, Double> stats = service.getLatencyStats("1m");

        assertThat(stats).containsEntry("p50", 120.5).containsEntry("p95", 350.25).containsEntry("avg", 200.0);
    }

    @Test
    void ttftStatsReadParsesStringHashEntries() {
        when(hashOps.entries(TTFT_KEY)).thenReturn(Map.of(
                "p50", "300.0", "p95", "800.0", "p99", "1500.5"));

        Map<String, Long> stats = service.getTTFTStats("1m");

        assertThat(stats).containsEntry("p50", 300L).containsEntry("p95", 800L).containsEntry("p99", 1501L);
    }
}
