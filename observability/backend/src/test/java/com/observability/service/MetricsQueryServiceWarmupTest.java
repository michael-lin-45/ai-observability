package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.RealtimeMetricsVO;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.RedisMetricsSnapshotRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.doAnswer;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;

class MetricsQueryServiceWarmupTest {

    @Test
    void legacyRealtimeWarmupIsDisabledByDefault() {
        MetricsQueryService service = spy(service());
        doReturn(mock(RealtimeMetricsVO.class)).when(service).getRealtime();

        service.warmupRealtimeOnStartup();

        verify(service, after(200).never()).getRealtime();
    }

    @Test
    void legacyRealtimeWarmupCanBeExplicitlyEnabled() throws InterruptedException {
        MetricsQueryService service = spy(service());
        var completed = new java.util.concurrent.CountDownLatch(1);
        doAnswer(invocation -> {
            completed.countDown();
            return mock(RealtimeMetricsVO.class);
        }).when(service).getRealtime();
        service.configureLegacyRealtimeWarmup(true);

        service.warmupRealtimeOnStartup();

        // Synchronize with the daemon; this is a functional test, not a 1s SLO.
        assertTrue(completed.await(10, java.util.concurrent.TimeUnit.SECONDS), "enabled warmup must execute");
    }

    private MetricsQueryService service() {
        return new MetricsQueryService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(RedisMetricsSnapshotRepository.class),
                mock(SpanRepository.class),
                new ObjectMapper(),
                mock(AIInsightsService.class),
                mock(TraceQueryService.class));
    }
}
