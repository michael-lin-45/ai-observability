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

    @Test
    void missingAndExplicitFalseRangeSwitchStayDisabled() {
        for (String value : new String[]{"", "false"}) {
            var runner = value.isEmpty() ? contextRunner : contextRunner.withPropertyValues(
                    "observability.metrics.run005-range-summary-v1-enabled=" + value);
            runner.run(context -> {
                var result = context.getBean(SqlMetricQueryAdapter.class).query(MetricRangeSummaryTest.query());
                assertThat(result.rangeSummary().state()).isEqualTo("NOT_ENABLED");
            });
        }
    }

    @Test
    void explicitTrueStillRefusesUnavailableBaselineOrSource() {
        contextRunner.withPropertyValues("observability.metrics.run005-range-summary-v1-enabled=true")
                .run(context -> assertThat(context.getBean(SqlMetricQueryAdapter.class)
                        .query(MetricRangeSummaryTest.query()).rangeSummary().reason()).isEqualTo("NO_RECEIVED_INTERVALS"));
    }

    @Test
    void explicitTrueWithIncompleteBaselineRemainsUnavailable() throws Exception {
        var rows = MetricRangeSummaryTest.rows();
        contextRunner.withPropertyValues("observability.metrics.run005-range-summary-v1-enabled=true")
                .run(context -> {
                    org.mockito.Mockito.when(context.getBean(MetricFactRepository.class)
                            .findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                                    org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),
                                    org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(rows);
                    var q = new MetricQuery("RUN-005", MetricRangeSummaryTest.query().canonicalName(),
                            java.time.Instant.parse("2026-11-07T17:05:00Z"), MetricRangeSummaryTest.TO,
                            "5m", java.util.Map.of(), MetricRangeSummaryTest.SYSTEM,
                            java.util.List.of(MetricRangeSummaryTest.SYSTEM));
                    var summary = context.getBean(SqlMetricQueryAdapter.class).query(q).rangeSummary();
                    assertThat(summary.state()).isEqualTo("UNAVAILABLE");
                    assertThat(summary.reason()).isEqualTo("LEFT_BASELINE_MISSING");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @Import({SqlMetricQueryAdapter.class, Run005RangeSummaryV1.class})
    static class AdapterConfiguration {
    }
}
