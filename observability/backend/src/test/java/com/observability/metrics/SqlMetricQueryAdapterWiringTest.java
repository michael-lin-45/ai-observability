package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SqlMetricQueryAdapterWiringTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory().setConversionService(
                    ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(AdapterConfiguration.class)
            .withBean(MetricFactRepository.class, () -> mock(MetricFactRepository.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(BackendMetricCatalog.class, BackendMetricCatalog::new);

    @Test
    void defaultSpringConfigurationSelectsTheRuntimeConstructor() {
        contextRunner.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(SqlMetricQueryAdapter.class));
    }

    @Configuration(proxyBeanMethods = false)
    @Import(SqlMetricQueryAdapter.class)
    static class AdapterConfiguration {
    }
}
