package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.RedisMetricsSnapshotRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SecurityAuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * purge 参数边界与审计准入：非法 days 或审计失败时，必须在任何整行删除之前停止。
 */
class AdminPurgeBoundaryTest {

    private SpanRepository spanRepository;
    private MetricsAggRepository metricsAggRepository;
    private RedisMetricsSnapshotRepository snapshotRepository;
    private LogRepository logRepository;
    private SecurityAuditService securityAuditService;
    private AdminController controller;
    private HttpServletRequest request;

    @BeforeEach
    void setUp() {
        spanRepository = mock(SpanRepository.class);
        metricsAggRepository = mock(MetricsAggRepository.class);
        snapshotRepository = mock(RedisMetricsSnapshotRepository.class);
        logRepository = mock(LogRepository.class);
        securityAuditService = mock(SecurityAuditService.class);
        request = mock(HttpServletRequest.class);
        controller = new AdminController(spanRepository, metricsAggRepository, snapshotRepository,
                logRepository, securityAuditService,
                Clock.fixed(Instant.parse("2026-11-08T10:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void days非正数先审计拒绝再返回400且不删除任何行() {
        ApiResponse<Map<String, Object>> response = controller.purge(0, null, request);

        assertThat(response.getCode()).isEqualTo(400);
        assertThat(response.getMessage()).contains("days must be greater than 0");
        verify(securityAuditService).record(any(), eq("PURGE"), eq("ADMIN"), eq("purge"),
                eq("DENIED"), anyMap(), any());
        verifyNoInteractions(spanRepository, metricsAggRepository, snapshotRepository, logRepository);
    }

    @Test
    void 负数days同样拒绝() {
        ApiResponse<Map<String, Object>> response = controller.purge(-3, null, request);

        assertThat(response.getCode()).isEqualTo(400);
        verifyNoInteractions(spanRepository, metricsAggRepository, snapshotRepository, logRepository);
    }

    @Test
    void 审计准入失败时返回503且不执行整行删除() {
        doThrow(new IllegalStateException("audit down")).when(securityAuditService)
                .record(any(), anyString(), anyString(), anyString(), anyString(), anyMap(), any());

        ApiResponse<Map<String, Object>> response = controller.purge(2, null, request);

        assertThat(response.getCode()).isEqualTo(503);
        assertThat(response.getMessage()).contains("purge not executed");
        verifyNoInteractions(spanRepository, metricsAggRepository, snapshotRepository, logRepository);
    }
}
