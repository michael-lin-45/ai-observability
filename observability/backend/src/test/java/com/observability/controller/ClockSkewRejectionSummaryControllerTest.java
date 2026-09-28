package com.observability.controller;

import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.ObsMetricRejectionRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClockSkewRejectionSummaryControllerTest {

    @Test
    void summaryCombinesPersistedAndPendingClockSkewCountsWithoutOtherReasons() {
        ObsMetricRejectionRepository repository = mock(ObsMetricRejectionRepository.class);
        when(repository.sumClockSkewCounts()).thenReturn(7L);
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        ledger.record("system-a", "chat", "CLOCK_SKEW_NEGATIVE_DURATION", null);
        ledger.record("system-b", "tool", "CLOCK_SKEW_OUT_OF_ORDER", null);
        ledger.record("system-a", "token", "UNMAPPED", null);

        var response = new ClockSkewRejectionSummaryController(repository, ledger).getSummary();

        assertThat(response.getCode()).isZero();
        assertThat(response.getData()).containsEntry("count", 9L);
        assertThat(response.getData()).containsEntry("sourceStatus", "FRESH");
        verify(repository).sumClockSkewCounts();
    }
}
