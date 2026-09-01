package com.observability.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Property-controlled owner of periodic alert evaluation.
 *
 * <p>The engine remains available when scheduling is disabled, so query APIs and
 * operator-triggered evaluation do not depend on scheduler ownership. DEMO mode
 * enables this bean by default. A production cluster must enable it only on the
 * elected scheduler instance, or replace it with the bank's distributed job platform.</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "observability.alerts",
        name = "scheduler-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class AlertEvaluationScheduler {

    private final AlertEngineService alertEngineService;
    private volatile boolean applicationReady;

    public AlertEvaluationScheduler(AlertEngineService alertEngineService) {
        this.alertEngineService = alertEngineService;
    }

    @EventListener(ApplicationReadyEvent.class)
    void onApplicationReady(ApplicationReadyEvent ignored) {
        applicationReady = true;
    }

    @Scheduled(fixedRateString = "${observability.alerts.evaluation-interval-ms:30000}")
    public void evaluateRules() {
        // Scheduled tasks may fire before ApplicationRunner beans. SchemaInitializer is an
        // ApplicationRunner, so wait for ApplicationReadyEvent instead of guessing a delay.
        if (!applicationReady) {
            return;
        }
        alertEngineService.evaluateRules();
    }
}
