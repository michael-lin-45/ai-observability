package com.observability.service;

import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class AlertEvaluationSchedulerTest {

    @Test
    void scheduledEvaluationWaitsUntilAllApplicationRunnersHaveCompleted() {
        AlertEngineService engine = mock(AlertEngineService.class);
        AlertEvaluationScheduler scheduler = new AlertEvaluationScheduler(engine);

        scheduler.evaluateRules();
        verifyNoInteractions(engine);

        scheduler.onApplicationReady(null);
        scheduler.evaluateRules();
        verify(engine).evaluateRules();
    }
}
