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
        when(repository.sumClockSkewCountsScoped(java.util.List.of("system-a"))).thenReturn(7L);
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();
        ledger.record("system-a", "chat", "CLOCK_SKEW_NEGATIVE_DURATION", null);
        ledger.record("system-b", "tool", "CLOCK_SKEW_OUT_OF_ORDER", null);
        ledger.record("system-a", "token", "UNMAPPED", null);

        var controller = new ClockSkewRejectionSummaryController(repository, ledger);
        var scope=mock(com.observability.security.SystemScopeService.class);
        when(scope.requireReadableSystems(null,null)).thenReturn(java.util.List.of("system-a"));
        org.springframework.test.util.ReflectionTestUtils.setField(controller,"systemScopeService",scope);
        var response=controller.getSummary(null,null);

        assertThat(response.getCode()).isZero();
        assertThat(response.getData()).containsEntry("count", 8L);
        assertThat(response.getData()).containsEntry("sourceStatus", "FRESH");
        verify(repository).sumClockSkewCountsScoped(java.util.List.of("system-a"));
        assertThat(response.getMeta()).containsEntry("applied_systems",java.util.List.of("system-a"));
    }

    @Test
    void missingHumanScopeNeverFallsBackToAllSystems() {
        var controller=new ClockSkewRejectionSummaryController(mock(ObsMetricRejectionRepository.class),MetricRejectionLedger.memoryOnly());
        org.assertj.core.api.Assertions.assertThatThrownBy(controller::getSummary)
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
}
