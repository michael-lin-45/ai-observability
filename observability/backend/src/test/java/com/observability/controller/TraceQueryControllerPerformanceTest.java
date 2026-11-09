package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.repository.SpanRepository;
import com.observability.security.SecurityAuditService;
import com.observability.security.SystemScopeService;
import com.observability.service.TraceQueryService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TraceQueryControllerPerformanceTest {

    private final SpanRepository spanRepository = mock(SpanRepository.class);
    private final TraceQueryController controller = new TraceQueryController(
            mock(TraceQueryService.class), spanRepository,
            mock(SystemScopeService.class), mock(SecurityAuditService.class),
            mock(com.observability.process.ProcessEventReader.class), java.time.Clock.systemUTC());

    @Test
    void traceHealthUsesAProjectionProbeInsteadOfThePaginatedListQuery() {
        org.mockito.Mockito.when(spanRepository.findAnySpanSince(any()))
                .thenReturn(List.of(1));

        ApiResponse<Map<String, Object>> response = controller.traceHealth();

        assertThat(response.getCode()).isZero();
        assertThat(response.getData()).containsEntry("status", "UP");
        verify(spanRepository).findAnySpanSince(any());
    }
}
