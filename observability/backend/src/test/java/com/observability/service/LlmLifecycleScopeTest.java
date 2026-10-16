package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.model.SpanEntity;
import com.observability.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DataJpaTest(showSql=false, properties="spring.jpa.hibernate.ddl-auto=create-drop")
class LlmLifecycleScopeTest {
    @Autowired SpanRepository spans;
    @Test
    void sqlFallbackRequiresRawFactsAndNeverUsesSpansAsTheirSubstitute() {
        Instant at = Instant.now().minusSeconds(60);
        spans.saveAndFlush(span("a", "OK", at));
        spans.saveAndFlush(span("b", "ERROR", at));
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = new MetricsQueryService(mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class), mock(RedisMetricsSnapshotRepository.class), spans,
                new ObjectMapper(), mock(AIInsightsService.class), mock(TraceQueryService.class),
                catalog, new DerivedMetricEvaluator(), new MetricThresholdEvaluator());
        service.configureGovernedMetricPorts(q -> MetricQueryResult.noData(q,"prometheus"),
                q -> MetricQueryResult.noData(q,"sql"), "sql");
        MetricQuery query = catalog.governQuery("REL-018", null, at.minusSeconds(240),
                at.plusSeconds(60), "5m", Map.of()).withGrantedSystemKeys(List.of("a"));

        MetricQueryResult result = service.queryGoverned(query);
        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.queryGoverned(query.withSystemKey("b")))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    private SpanEntity span(String system, String status, Instant at) {
        SpanEntity s = new SpanEntity(); s.setSystemKey(system); s.setTraceId("llm-"+system);
        s.setSpanId("call-"+system); s.setStartTime(at); s.setEndTime(at.plusMillis(100));
        s.setOperationName("llm:test-model"); s.setStatusCode(status); s.setAttributes("{}"); return s;
    }
}
