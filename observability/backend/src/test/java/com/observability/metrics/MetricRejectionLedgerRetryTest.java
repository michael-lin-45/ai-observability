package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetricRejectionLedgerRetryTest {

    @Test
    void failedDurableFlushRequeuesTheCountForTheNextScheduledAttempt() {
        ObsMetricRejectionRepository repository = mock(ObsMetricRejectionRepository.class);
        when(repository.findBySystemKeyAndSourceMetricNameAndReason("system-a", "chat", "CLOCK_SKEW_NEGATIVE_DURATION"))
                .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenThrow(new IllegalStateException("temporary database outage"));
        MetricRejectionLedger ledger = new MetricRejectionLedger(repository, 32);
        ledger.record("system-a", "chat", "CLOCK_SKEW_NEGATIVE_DURATION", null);

        ledger.flush();

        assertThat(ledger.pendingCount("system-a", "chat", "CLOCK_SKEW_NEGATIVE_DURATION")).isEqualTo(1);
    }
}
