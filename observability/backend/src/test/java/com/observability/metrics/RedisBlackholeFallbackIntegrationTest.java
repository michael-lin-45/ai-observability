package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

class RedisBlackholeFallbackIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-08-25T10:05:00Z");

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(RedisAutoConfiguration.class));

    @Test
    void applicationDefaultLimitsBothConnectionAndCommandTimeouts() {
        contextRunner.run(context -> {
            RedisProperties properties = context.getBean(RedisProperties.class);
            assertThat(properties.getConnectTimeout()).isEqualTo(Duration.ofMillis(250));
            assertThat(properties.getTimeout()).isEqualTo(Duration.ofMillis(250));
        });
    }

    @Test
    void firstQueryAgainstBlackholeRedisReturnsSourceWithinInterfaceBudget() {
        contextRunner
                .withPropertyValues(
                        "spring.data.redis.host=192.0.2.1",
                        "spring.data.redis.port=6379",
                        "spring.data.redis.connect-timeout=100ms",
                        "spring.data.redis.timeout=100ms")
                .run(context -> {
                    StringRedisTemplate redis = context.getBean(StringRedisTemplate.class);
                    CachedMetricQueryService cache = new CachedMetricQueryService(
                            redis,
                            new ObjectMapper().registerModule(new JavaTimeModule()),
                            Clock.fixed(NOW, ZoneOffset.UTC),
                            "workbuddy:obs:v1:blackhole-test",
                            Duration.ofMinutes(1),
                            Duration.ofMinutes(10),
                            Duration.ofSeconds(30),
                            262_144);
                    MetricQuery query = new MetricQuery(
                            "RUN-005",
                            "gen_ai.client.operation.duration",
                            NOW.minusSeconds(600),
                            NOW,
                            "5m",
                            Map.of());

                    MetricQueryResult result = assertTimeout(
                            Duration.ofSeconds(2),
                            () -> cache.query(query, () -> fresh(query)));

                    assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
                    assertThat(result.source()).isEqualTo("sql-fallback");
                });
    }

    private MetricQueryResult fresh(MetricQuery query) {
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(),
                List.of(new MetricPoint(
                        NOW, 420.0, 40.0, 16_800.0,
                        250.0, 780.0, 1_100.0, Map.of())),
                MetricDataStatus.FRESH,
                NOW.minusSeconds(15),
                15,
                "sql-fallback");
    }
}
