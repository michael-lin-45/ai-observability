package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.redis.ObservabilityRedisKeys;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CachedMetricQueryServiceConditionTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory().setConversionService(
                    ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(CacheTestConfiguration.class)
            .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
            .withBean(ObservabilityRedisKeys.class,
                    () -> new ObservabilityRedisKeys("workbuddy:obs:v1:test"))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void cacheCanBeCompletelyDisabledWithoutCreatingTheBean() {
        contextRunner
                .withPropertyValues("observability.metrics.cache.enabled=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean(CachedMetricQueryService.class));
    }

    @Test
    void cacheIsEnabledByDefaultForTheDemoProfile() {
        contextRunner.run(context -> assertThat(context)
                .hasSingleBean(CachedMetricQueryService.class));
    }

    @Configuration(proxyBeanMethods = false)
    @Import(CachedMetricQueryService.class)
    static class CacheTestConfiguration {
    }
}
