package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CachedMetricQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-25T10:05:00Z");
    private static final Duration TTL = Duration.ofMinutes(1);
    private static final Duration FRESHNESS = Duration.ofMinutes(10);
    private static final String NAMESPACE = "workbuddy:obs:v1:test";

    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private ObjectMapper objectMapper;
    private CachedMetricQueryService cache;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        cache = new CachedMetricQueryService(
                redis,
                objectMapper,
                Clock.fixed(NOW, ZoneOffset.UTC),
                NAMESPACE,
                TTL,
                FRESHNESS,
                262_144);
    }

    @Test
    void cacheMissQueriesSourceAndWritesVersionedNamespacedEntry() {
        when(values.get(anyString())).thenReturn(null);
        AtomicInteger sourceCalls = new AtomicInteger();

        MetricQueryResult result = cache.query(query(), () -> {
            sourceCalls.incrementAndGet();
            return fresh("prometheus", NOW.minusSeconds(15));
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("prometheus");
        assertThat(sourceCalls).hasValue(1);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(values).set(key.capture(), anyString(), eq(TTL));
        assertThat(key.getValue()).startsWith(NAMESPACE + ":metrics:query:");
        assertThat(key.getValue()).doesNotContain("bank-model-v1");
    }

    @Test
    void catalogVersionChangeUsesANewCacheKey() {
        AtomicReference<String> catalogVersion = new AtomicReference<>("2026-09-11.1");
        CachedMetricQueryService versionedCache = new CachedMetricQueryService(
                redis,
                objectMapper,
                Clock.fixed(NOW, ZoneOffset.UTC),
                NAMESPACE,
                TTL,
                FRESHNESS,
                catalogVersion::get,
                262_144);
        when(values.get(anyString())).thenReturn(null);

        versionedCache.query(query(), () -> fresh("prometheus", NOW.minusSeconds(15)));
        catalogVersion.set("2026-09-11.2");
        versionedCache.query(query(), () -> fresh("prometheus", NOW.minusSeconds(14)));

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(values, times(2)).get(keys.capture());
        assertThat(keys.getAllValues()).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void cacheHitAvoidsSourceAndMakesCacheProvenanceVisible() throws Exception {
        when(values.get(anyString())).thenReturn(objectMapper.writeValueAsString(
                fresh("prometheus", NOW.minusSeconds(15))));

        MetricQueryResult result = cache.query(query(), () -> {
            throw new AssertionError("source must not be queried on cache hit");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("redis-cache");
        assertThat(result.freshnessSeconds()).isEqualTo(15);
        verify(values, never()).set(anyString(), anyString(), eq(TTL));
    }

    @Test
    void oldCachedFactIsMarkedStaleInsteadOfPretendingFresh() throws Exception {
        when(values.get(anyString())).thenReturn(objectMapper.writeValueAsString(
                fresh("prometheus", NOW.minusSeconds(601))));

        MetricQueryResult result = cache.query(query(), () -> {
            throw new AssertionError("source must not be queried on cache hit");
        });

        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.source()).isEqualTo("redis-cache");
        assertThat(result.freshnessSeconds()).isEqualTo(601);
    }

    @Test
    void redisReadFailureSkipsWriteAndOpensCooldownWithoutMaskingSource() {
        when(values.get(anyString()))
                .thenThrow(new RedisConnectionFailureException("redis unavailable"));
        doThrow(new RedisConnectionFailureException("redis unavailable"))
                .when(values).set(anyString(), anyString(), eq(TTL));

        MetricQueryResult first = cache.query(
                query(), () -> fresh("sql-fallback", NOW.minusSeconds(15)));
        MetricQueryResult second = cache.query(
                query(), () -> fresh("sql-fallback", NOW.minusSeconds(14)));

        assertThat(first.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(second.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(first.source()).isEqualTo("sql-fallback");
        assertThat(second.source()).isEqualTo("sql-fallback");
        verify(values, times(1)).get(anyString());
        verify(values, never()).set(anyString(), anyString(), eq(TTL));
    }

    @ParameterizedTest
    @EnumSource(value = MetricDataStatus.class,
            names = {"WAITING_SOURCE", "NOT_IMPLEMENTED", "UNAVAILABLE"})
    void nonNumericSourceStatesAreNotCached(MetricDataStatus status) {
        when(values.get(anyString())).thenReturn(null);
        MetricQuery query = query();

        MetricQueryResult result = cache.query(
                query, () -> new MetricQueryResult(
                        query.metricId(), query.canonicalName(), query.window(), List.of(),
                        status, null, -1, "prometheus"));

        assertThat(result.status()).isEqualTo(status);
        verify(values, never()).set(anyString(), anyString(), eq(TTL));
    }

    @Test
    void corruptEntryIsIgnoredAndReplacedFromTheSource() {
        when(values.get(anyString())).thenReturn("{not-json");

        MetricQueryResult result = cache.query(
                query(), () -> fresh("sql-fallback", NOW.minusSeconds(15)));

        assertThat(result.source()).isEqualTo("sql-fallback");
        verify(values).set(anyString(), anyString(), eq(TTL));
    }

    @Test
    void oversizedEntryIsReturnedButNotWrittenToRedis() {
        CachedMetricQueryService tinyCache = new CachedMetricQueryService(
                redis, objectMapper, Clock.fixed(NOW, ZoneOffset.UTC),
                NAMESPACE, TTL, FRESHNESS, 1);
        when(values.get(anyString())).thenReturn(null);

        MetricQueryResult result = tinyCache.query(
                query(), () -> fresh("prometheus", NOW.minusSeconds(15)));

        assertThat(result.points()).hasSize(1);
        verify(values, never()).set(anyString(), anyString(), eq(TTL));
    }

    @Test
    void concurrentMissesShareOneSourceQueryAndOneCacheWrite() throws Exception {
        AtomicInteger redisReads = new AtomicInteger();
        CountDownLatch secondRead = new CountDownLatch(1);
        when(values.get(anyString())).thenAnswer(invocation -> {
            if (redisReads.incrementAndGet() == 2) {
                secondRead.countDown();
            }
            return null;
        });
        AtomicInteger sourceCalls = new AtomicInteger();
        CountDownLatch sourceStarted = new CountDownLatch(1);
        CountDownLatch releaseSource = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var source = (java.util.function.Supplier<MetricQueryResult>) () -> {
                sourceCalls.incrementAndGet();
                sourceStarted.countDown();
                try {
                    if (!releaseSource.await(2, TimeUnit.SECONDS)) {
                        throw new AssertionError("source release timed out");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
                return fresh("prometheus", NOW.minusSeconds(15));
            };

            Future<MetricQueryResult> first = executor.submit(() -> cache.query(query(), source));
            assertThat(sourceStarted.await(1, TimeUnit.SECONDS)).isTrue();
            Future<MetricQueryResult> second = executor.submit(() -> cache.query(query(), source));
            assertThat(secondRead.await(1, TimeUnit.SECONDS)).isTrue();
            releaseSource.countDown();

            assertThat(first.get(2, TimeUnit.SECONDS).points()).hasSize(1);
            assertThat(second.get(2, TimeUnit.SECONDS).points()).hasSize(1);
            assertThat(sourceCalls).hasValue(1);
            verify(values, times(1)).set(anyString(), anyString(), eq(TTL));
        } finally {
            releaseSource.countDown();
            executor.shutdownNow();
        }
    }

    private MetricQuery query() {
        return new MetricQuery(
                "RUN-005",
                "gen_ai.client.operation.duration",
                NOW.minusSeconds(600),
                NOW,
                "5m",
                Map.of("model", "bank-model-v1"));
    }

    private MetricQueryResult fresh(String source, Instant updatedAt) {
        return new MetricQueryResult(
                "RUN-005",
                "gen_ai.client.operation.duration",
                "5m",
                List.of(new MetricPoint(
                        NOW, 420.0, 40.0, 16_800.0,
                        250.0, 780.0, 1_100.0,
                        Map.of("model", "bank-model-v1"))),
                MetricDataStatus.FRESH,
                updatedAt,
                Duration.between(updatedAt, NOW).toSeconds(),
                source);
    }
}
