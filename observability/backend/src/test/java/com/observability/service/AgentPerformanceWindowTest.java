package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentPerformanceWindowTest {
    private final List<MetricQuery> queries = new ArrayList<>();
    private final SystemQueryScope scope = new SystemQueryScope("mbank-demo", Set.of("mbank-demo"));
    private final Instant end = Instant.parse("2025-01-02T00:00:00Z");

    private AgentPerformanceService service() {
        var mapper = new ObjectMapper();
        var spans = mock(SpanRepository.class);
        var adapter = new ScopedAuxiliaryMetrics(q -> {
            queries.add(q);
            return MetricQueryResult.noData(q, "window-fixture");
        }, new BackendMetricCatalog(), mapper);
        var service = new AgentPerformanceService(null, spans, null, mapper);
        ReflectionTestUtils.setField(service, "scopedMetrics", adapter);
        return service;
    }
    private void assertHistoricalWindow() {
        assertThat(queries).hasSize(3).allSatisfy(q -> {
            assertThat(q.to()).isEqualTo(end);
            assertThat(q.from()).isEqualTo(end.minusSeconds(86400));
            assertThat(q.grantedSystemKeys()).containsExactly("mbank-demo");
        });
    }
    @Test void performanceAnchorsOmittedStartToHistoricalEnd() {
        service().getPerformance(null, end, "llm", scope);
        assertHistoricalWindow();
    }
    @Test void boxplotAnchorsOmittedStartToHistoricalEnd() {
        service().getBoxplotData(null, end, "llm", scope);
        assertHistoricalWindow();
    }
    @Test void scatterAnchorsOmittedStartToHistoricalEnd() {
        service().getScatterData(null, end, "llm", scope);
        assertHistoricalWindow();
    }
    @Test void omittedRangeIsExactly24HoursForAllThreeViews() {
        var service = service();
        service.getPerformance(null, null, "llm", scope);
        service.getBoxplotData(null, null, "llm", scope);
        service.getScatterData(null, null, "llm", scope);
        assertThat(queries).hasSize(9).allSatisfy(q ->
                assertThat(Duration.between(q.from(), q.to())).isEqualTo(Duration.ofHours(24)));
    }
    @Test void explicitOversizedRangeIsNotSilentlyTruncated() {
        var service = service();
        assertThatThrownBy(() -> service.getPerformance(end.minusSeconds(86401), end, "llm", scope))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("range");
        assertThat(queries).isEmpty();
    }
}
