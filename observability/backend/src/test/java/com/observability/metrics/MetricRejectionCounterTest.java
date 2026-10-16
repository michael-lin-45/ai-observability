package com.observability.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetricRejectionCounterTest {
    @Test void registeredCounterCountsOnlyUnmappedAttemptsNotIdentityOrFlush() {
        try (var context = context(null)) {
            MeterRegistry registry = context.getBean(MeterRegistry.class);
            MetricRejectionLedger ledger = context.getBean(MetricRejectionLedger.class);
            Counter counter = registry.find("obs.metric.unmapped.count").counter();
            assertThat(counter).as("real registry must contain the contract counter at startup").isNotNull();
            assertThat(counter.count()).isZero();
            ledger.record("UNKNOWN", "ghost", "UNREGISTERED_SYSTEM", null);
            ledger.record("a", "metric", "PERSIST_FAILED", null);
            assertThat(counter.count()).isZero();
            ledger.record("a", "private-input-not-a-tag", "UNMAPPED", null);
            ledger.record("b", "another-input", "UNMAPPED", null);
            assertThat(counter.count()).isEqualTo(2);
            assertThat(counter.getId().getTags()).isEmpty();
            ledger.flush(); ledger.flush();
            assertThat(counter.count()).isEqualTo(2);
        }
    }

    @Test void failedPersistenceFlushRetriesDoNotBecomeNewUnmappedAttempts() {
        var repository = mock(ObsMetricRejectionRepository.class);
        when(repository.findBySystemKeyAndSourceMetricNameAndReason(anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("isolated unavailable store"));
        try (var context = context(repository)) {
            var ledger = context.getBean(MetricRejectionLedger.class);
            Counter counter = context.getBean(MeterRegistry.class).find("obs.metric.unmapped.count").counter();
            assertThat(counter).isNotNull();
            ledger.record("a", "unmapped", "UNMAPPED", null);
            ledger.flush(); ledger.flush();
            assertThat(counter.count()).isEqualTo(1);
            assertThat(ledger.pendingCount("a", "unmapped", "UNMAPPED")).isEqualTo(1);
        }
    }

    private AnnotationConfigApplicationContext context(ObsMetricRejectionRepository repository) {
        var context = new AnnotationConfigApplicationContext();
        context.registerBean(MeterRegistry.class, SimpleMeterRegistry::new);
        context.registerBean(MetricRejectionLedger.class, () -> new MetricRejectionLedger(repository, 2));
        context.refresh();
        return context;
    }
}
