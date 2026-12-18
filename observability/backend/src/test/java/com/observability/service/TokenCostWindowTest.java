package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class TokenCostWindowTest {
    private final List<MetricQuery> queries = new ArrayList<>();
    private final SystemQueryScope scope = new SystemQueryScope("mbank-demo", Set.of("mbank-demo"));
    private TokenCostService service() {
        var mapper = new ObjectMapper();
        var adapter = new ScopedAuxiliaryMetrics(q -> {
            queries.add(q);
            return MetricQueryResult.noData(q, "window-fixture");
        }, new BackendMetricCatalog(), mapper);
        var service = new TokenCostService(null, null, null, mapper);
        ReflectionTestUtils.setField(service, "scopedMetrics", adapter);
        return service;
    }
    @Test void omittedRangeUsesOneExactly24HourWindowForEveryView() {
        var service = service();
        service.getTrend(null, null, "model", scope);
        service.getBreakdown(null, null, scope);
        service.getDetailTable(null, null, scope);
        assertThat(queries).hasSize(6).allSatisfy(q -> {
            assertThat(Duration.between(q.from(), q.to())).isEqualTo(Duration.ofHours(24));
            assertThat(q.grantedSystemKeys()).containsExactly("mbank-demo");
        });
    }
    @Test void omittedStartIsAnchoredToTheExplicitHistoricalEndNotTheWallClock() {
        var service = service();
        Instant end = Instant.parse("2025-01-02T00:00:00Z");
        service.getTrend(null, end, "model", scope);
        service.getBreakdown(null, end, scope);
        service.getDetailTable(null, end, scope);
        assertThat(queries).hasSize(6).allSatisfy(q -> {
            assertThat(q.to()).isEqualTo(end);
            assertThat(q.from()).isEqualTo(end.minusSeconds(86400));
        });
    }
    @Test void explicitOversizedRangeStillFailsBeforeQueryingFacts() {
        var service = service();
        Instant end = Instant.parse("2025-01-02T00:00:00Z");
        assertThatThrownBy(() -> service.getTrend(end.minusSeconds(90L * 86400 + 1), end, "model", scope))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("range");
        assertThat(queries).isEmpty();
    }
}
