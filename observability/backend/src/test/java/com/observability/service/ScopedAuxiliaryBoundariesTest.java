package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.model.SpanEntity;
import com.observability.security.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ScopedAuxiliaryBoundariesTest {
    @Test
    void absentSessionSamplesDoNotBecomeZeroPercentSatisfactionOrConversion() {
        var sessions=mock(com.observability.repository.SessionRepository.class);
        when(sessions.findScopedByTimeRange(any(),any(),any())).thenReturn(List.of());
        var scope=new SystemQueryScope(null,Set.of("a"));
        var satisfaction=new SatisfactionService(sessions,null,null).getSatisfaction(null,null,scope);
        assertThat(satisfaction.get("satisfiedRate")).isNull();
        var funnel=new ConversionFunnelService(sessions).getFunnel(null,null,scope);
        assertThat((List<?>)funnel.get("stages")).allSatisfy(row -> assertThat(((Map<?,?>)row).get("rate")).isNull());
    }

    @Test
    void explicitSystemKeyNarrowsTheMetricPortNotOnlyResponseMetadata() {
        var port=mock(MetricQueryPort.class);
        when(port.query(any())).thenAnswer(call -> MetricQueryResult.noData(call.getArgument(0),"fixture"));
        var adapter=new ScopedAuxiliaryMetrics(port,new BackendMetricCatalog(),new ObjectMapper());
        adapter.query("RUN-011",Instant.now().minusSeconds(600),Instant.now(),"5m",new SystemQueryScope("a",Set.of("a","b")));
        var captured=org.mockito.ArgumentCaptor.forClass(MetricQuery.class);verify(port).query(captured.capture());
        assertThat(captured.getValue().grantedSystemKeys()).containsExactly("a");
        assertThat(captured.getValue().systemKey()).isEqualTo("a");
    }
    @Test
    void agentKeepsMetricStateAndDoesNotInventCallsOrDurationFromTokenFacts() {
        var spans=mock(com.observability.repository.SpanRepository.class);
        when(spans.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(any(),any(),any())).thenReturn(List.of());
        var at=Instant.now().minusSeconds(600);var mapper=new ObjectMapper();
        var adapter=new ScopedAuxiliaryMetrics(q -> "RUN-011".equals(q.metricId())
                ? new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),List.of(new MetricPoint(at,10.0,
                null,null,null,null,null,Map.of("model","m"),"a")),MetricDataStatus.STALE,at,700,"fixture")
                : MetricQueryResult.noData(q,"fixture"),new BackendMetricCatalog(),mapper);
        var service=new AgentPerformanceService(null,spans,null,mapper);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"scopedMetrics",adapter);
        var result=service.getPerformance(at.minusSeconds(300),Instant.now(),"llm",new SystemQueryScope(null,Set.of("a")));
        assertThat(result.get("source_states")).isInstanceOf(Map.class);
        assertThat(((Map<?,?>)result.get("source_states")).get("RUN-011")).isEqualTo("STALE");
        var kpis=(Map<?,?>)result.get("kpis");
        assertThat(kpis.get("totalCalls")).isNull();assertThat(kpis.get("avgLatency")).isNull();
        assertThat(kpis.get("errorRate")).isNull();
        assertThat(kpis.get("inputTokens")).isEqualTo(10L);
        assertThat(kpis.get("outputTokens")).isNull();
        assertThat(kpis.get("totalTokens")).isEqualTo(10L);
    }

    @Test
    void anUnsetToolOutcomeIsUnknownNotSuccess() {
        var spans=mock(com.observability.repository.SpanRepository.class);
        var span=new SpanEntity();span.setKind("TOOL");span.setOperationName("tool.lookup");
        span.setSystemKey("a");span.setStatusCode("UNSET");
        when(spans.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(any(),any(),any())).thenReturn(List.of(span));
        var service=new ToolStatsService(null);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"spans",spans);
        var result=service.getToolStats(null,null,new SystemQueryScope(null,Set.of("a")));
        var kpis=(Map<?,?>)result.get("kpis");
        assertThat(kpis.get("totalCalls")).isEqualTo(1L);assertThat(kpis.get("totalUnknown")).isEqualTo(1L);
        assertThat(kpis.get("totalSuccess")).isNull();assertThat(kpis.get("successRate")).isNull();
        assertThat(kpis.get("errorRate")).isNull();
    }

    @Test
    void completedScopeMigrationDoesNotRescanAnyAccountOnRestart() {
        var users=mock(com.observability.repository.AuthUserRepository.class);
        var scopes=mock(com.observability.repository.UserSystemScopeRepository.class);
        var states=mock(com.observability.repository.ObsMigrationStateRepository.class);
        var checkpoints=new ScopeMigrationCheckpoint(states);
        var completed=com.observability.model.ObsMigrationState.builder().state("COMPLETED").cutoffUserId(4L).build();
        when(states.findById(ScopeMigrationCheckpoint.KEY)).thenReturn(Optional.of(completed));
        var tm=mock(org.springframework.transaction.PlatformTransactionManager.class);
        when(tm.getTransaction(any())).thenReturn(mock(org.springframework.transaction.TransactionStatus.class));
        var bootstrap=new SystemScopeBootstrap(users,scopes,mock(com.observability.ingest.SystemDirectory.class),checkpoints,tm);
        assertThat(bootstrap.seedExistingAccounts()).isZero();
        verifyNoInteractions(users,scopes);
    }
}
