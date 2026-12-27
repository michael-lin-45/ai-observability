package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.*;

class VectorTimerFirstExportTest {
    private static final Instant EDGE = Instant.parse("2026-12-27T03:40:00Z");
    private static final String NAME = "db.vector.client.operation";

    private MetricFact sample(String key, int start, int end, int count, double sum) {
        var fact = new MetricFact();
        fact.setSystemKey("search"); fact.setMetricId("RUN-006"); fact.setCanonicalName(NAME);
        fact.setInstrument(MetricInstrument.TIMER); fact.setTemporality(MetricAggregationTemporality.CUMULATIVE);
        fact.setSource("otlp"); fact.setSourceSeriesKey(key.repeat(64)); fact.setAggWindow("raw");
        fact.setWindowStart(EDGE.plusSeconds(start)); fact.setWindowEnd(EDGE.plusSeconds(end));
        fact.setObservedAt(fact.getWindowEnd()); fact.setStatus(MetricDataStatus.FRESH);
        fact.setSampleCount((double) count); fact.setSampleSum(sum);
        fact.setTagsJson("{\"index\":\"" + key + "\"}");
        fact.setExplicitBoundsJson("[1000]"); fact.setBucketCountsJson("[" + count + ",0]");
        return fact;
    }

    private MetricQueryResult query(int from, int to, List<MetricFact> rows) {
        var repository = mock(MetricFactRepository.class);
        when(repository.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                eq("RUN-006"), eq(List.of("search")), any(), any())).thenReturn(rows);
        var sql = new SqlMetricQueryAdapter(repository, new ObjectMapper(),
                Clock.fixed(EDGE.plusSeconds(to), ZoneOffset.UTC), Duration.ofDays(1));
        return sql.query(new MetricQuery("RUN-006", NAME, EDGE.plusSeconds(from), EDGE.plusSeconds(to),
                "5m", Map.of()).withGrantedSystemKeys(List.of("search")));
    }

    @Test void internalBoundaryUsesExportEndOnceAndKeepsOtherSeriesAndSubsequentDelta() {
        var rows = List.of(sample("a", -3, 1, 1, 155.5651), sample("a", -3, 11, 1, 155.5651),
                sample("b", 151, 156, 1, 604.2481), sample("a", -3, 311, 2, 306.3627));
        var result = query(-300, 600, rows);
        assertThat(result.source()).isEqualTo("sql-first-export");
        assertThat(result.points()).extracting(MetricPoint::timestamp)
                .containsExactly(EDGE.plusSeconds(300), EDGE.plusSeconds(300), EDGE.plusSeconds(600));
        assertThat(result.points()).extracting(MetricPoint::count).containsExactly(1d, 1d, 1d);
        assertThat(result.points().get(0).value()).isEqualTo(155.5651);
        assertThat(result.points().get(1).value()).isEqualTo(604.2481);
        assertThat(result.points().get(2).value()).isCloseTo(150.7976, within(1e-6));
    }

    @Test void unknownPrefixOutOfScopeOrLongGapCannotBecomeAnObservation() {
        var first = sample("a", -3, 1, 1, 42);
        assertThat(query(0, 300, List.of(first)).points()).isEmpty();
        assertThat(query(-600, 300, List.of(sample("a", -301, 1, 1, 42))).points()).isEmpty();
        first.setSourceSeriesKey(null);
        assertThat(query(-300, 300, List.of(first)).points()).isEmpty();
        assertThat(query(-300, 300, List.of(sample("a", -3, 1, 0, 0))).points()).isEmpty();
    }
}
