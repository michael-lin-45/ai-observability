package com.observability.metrics;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PrometheusMetricQueryAdapterWiringTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory().setConversionService(
                    ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(AdapterConfiguration.class)
            .withBean(PrometheusRangeClient.class, () -> mock(PrometheusRangeClient.class))
            .withBean(BackendMetricCatalog.class, BackendMetricCatalog::new);

    @Test
    void defaultSpringConfigurationSelectsTheRuntimeConstructor() {
        contextRunner.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(PrometheusMetricQueryAdapter.class));
    }

    @Configuration(proxyBeanMethods = false)
    @Import(PrometheusMetricQueryAdapter.class)
    static class AdapterConfiguration {
    }
}
