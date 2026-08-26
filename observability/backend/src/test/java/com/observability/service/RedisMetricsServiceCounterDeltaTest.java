package com.observability.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 累积计数器（request/error）delta 累加语义测试。
 *
 * 背景：OTLP Sum（cumulative）每个导出周期全量重发累计值（值不变也重发），
 * 旧逻辑逐 dataPoint INCR +1 导致无用户访问时"访问次数"按导出频率虚涨。
 */
class RedisMetricsServiceCounterDeltaTest {

    private static final String NAMESPACE = "workbuddy:obs:v1:test:";
    private static final String WINDOW = "1m";
    private static final String SERIES = "series-a";
    private static final String COUNTER_KEY = NAMESPACE + "metrics:request_count:" + WINDOW;
    private static final String LAST_KEY = COUNTER_KEY + ":last:" + SERIES;

    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private RedisMetricsService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        service = new RedisMetricsService(redis, NAMESPACE);
    }

    @Test
    void firstObservationRecordsBaselineWithoutIncrement() {
        when(values.get(LAST_KEY)).thenReturn(null);

        service.incrRequestCountDelta(WINDOW, 57.0, SERIES);

        // 首次观测仅记录基线，不把历史累计值灌入当前窗口
        verify(values, never()).increment(anyString(), anyLong());
        verify(values).set(LAST_KEY, "57.0");
    }

    @Test
    void unchangedCumulativeResendDoesNotIncrement() {
        when(values.get(LAST_KEY)).thenReturn("57.0");

        service.incrRequestCountDelta(WINDOW, 57.0, SERIES);

        // 值未变化的重发是虚涨来源：不累加
        verify(values, never()).increment(anyString(), anyLong());
        verify(values).set(LAST_KEY, "57.0");
    }

    @Test
    void positiveDeltaIncrementsCounter() {
        when(values.get(LAST_KEY)).thenReturn("57.0");

        service.incrRequestCountDelta(WINDOW, 60.0, SERIES);

        verify(values).increment(COUNTER_KEY, 3L);
        verify(values).set(LAST_KEY, "60.0");
    }

    @Test
    void counterResetIncrementsByCurrentCumulative() {
        when(values.get(LAST_KEY)).thenReturn("60.0");

        service.incrRequestCountDelta(WINDOW, 2.0, SERIES);

        // 上游进程重启归零后重新累计：按当前值兜底
        verify(values).increment(COUNTER_KEY, 2L);
        verify(values).set(LAST_KEY, "2.0");
    }

    @Test
    void deltaAmountBelowOneIsNotApplied() {
        // DELTA temporality：amount<=0 直接忽略（无流量导出不累加）
        service.incrRequestCountBy(WINDOW, 0);
        verify(values, never()).increment(anyString(), anyLong());
    }

    @Test
    void deltaAmountIsAppliedDirectly() {
        service.incrRequestCountBy(WINDOW, 5);
        verify(values).increment(eq(COUNTER_KEY), eq(5L));
    }
}
