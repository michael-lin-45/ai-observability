package com.observability.service;

import com.observability.repository.RedisMetricsSnapshotRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class RedisH2SyncServiceConditionTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(SnapshotSyncTestConfiguration.class)
            .withBean(RedisMetricsService.class, () -> mock(RedisMetricsService.class))
            .withBean(RedisMetricsSnapshotRepository.class,
                    () -> mock(RedisMetricsSnapshotRepository.class));

    @Test
    void legacyRedisSnapshotSyncIsDisabledByDefault() {
        contextRunner.run(context -> assertThat(context)
                .doesNotHaveBean(RedisH2SyncService.class));
    }

    @Test
    void legacyRedisSnapshotSyncCanBeExplicitlyEnabledDuringMigration() {
        contextRunner
                .withPropertyValues(
                        "observability.metrics.legacy-snapshot-sync.enabled=true")
                .run(context -> assertThat(context)
                        .hasSingleBean(RedisH2SyncService.class));
    }

    @Test
    void applicationDoesNotScanJpaRepositoriesAsRedisRepositories() throws IOException {
        PropertySource<?> propertySource = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .get(0);

        assertThat(propertySource.getProperty("spring.data.redis.repositories.enabled"))
                .isEqualTo(false);
    }

    @Configuration(proxyBeanMethods = false)
    @Import(RedisH2SyncService.class)
    static class SnapshotSyncTestConfiguration {
    }
}
