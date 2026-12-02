package com.observability.service;

import com.observability.alert.RuleEvaluationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AlertEvaluationSchedulerConditionTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class);

    @Test
    void schedulerIsEnabledByDefaultForDemo() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AlertEngineService.class);
            assertThat(context).hasSingleBean(AlertEvaluationScheduler.class);
        });
    }

    @Test
    void disablingSchedulerKeepsEngineAvailableForQueriesAndManualEvaluation() {
        contextRunner
                .withPropertyValues("observability.alerts.scheduler-enabled=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(AlertEngineService.class);
                    assertThat(context).doesNotHaveBean(AlertEvaluationScheduler.class);
                });
    }

    @Test
    void scheduledTickDelegatesToTheEngineAfterApplicationIsReady() {
        AlertEngineService engine = mock(AlertEngineService.class);
        AlertEvaluationScheduler scheduler = new AlertEvaluationScheduler(engine);

        scheduler.onApplicationReady(null);
        scheduler.evaluateRules();

        verify(engine).evaluateRules();
    }

    @Configuration(proxyBeanMethods = false)
    @Import(AlertEvaluationScheduler.class)
    static class TestConfiguration {

        @Bean
        AlertEngineService alertEngineService() {
            return mock(AlertEngineService.class);
        }

        @Bean
        PlatformTransactionManager platformTransactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean("prometheusRuleEvaluationAdapter")
        RuleEvaluationPort prometheusRuleEvaluationAdapter() {
            return mock(RuleEvaluationPort.class);
        }

        @Bean("sqlRuleEvaluationAdapter")
        RuleEvaluationPort sqlRuleEvaluationAdapter() {
            return mock(RuleEvaluationPort.class);
        }
    }
}
