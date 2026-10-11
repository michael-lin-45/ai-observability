package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class SqlMetricWindowReadBudgetTest {
    @Test
    void dayRangeDoesNotRescanAllOldSamplesForEveryMinute() {
        var reads = new AtomicInteger();
        Instant from = Instant.parse("2026-10-10T00:00:00Z");
        var facts = new ArrayList<MetricFact>();
        for (int i = 0; i < 600; i++) {
            var fact = new MetricFact() {
                @Override public Instant getWindowEnd() { reads.incrementAndGet(); return super.getWindowEnd(); }
            };
            fact.setId((long) i + 1); fact.setSystemKey("native-jiuwen");
            fact.setMetricId("RUN-011"); fact.setCanonicalName("gen_ai.client.token.usage");
            fact.setWindowStart(from.minusSeconds(60)); fact.setWindowEnd(from.plusSeconds(i * 60L));
            fact.setObservedAt(from.plusSeconds(i * 60L)); fact.setAggWindow("raw");
            fact.setValue((double)i); fact.setSourceSeriesKey("producer-a");
            fact.setSource("otlp"); fact.setInstrument(MetricInstrument.COUNTER);
            fact.setTemporality(MetricAggregationTemporality.CUMULATIVE); fact.setStatus(MetricDataStatus.FRESH);
            fact.setTagsJson("{}"); fact.setExplicitBoundsJson("[]"); fact.setBucketCountsJson("[]");
            facts.add(fact);
        }
        var repository = mock(MetricFactRepository.class);
        when(repository.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                eq("RUN-011"), eq(List.of("native-jiuwen")), any(), any())).thenReturn(facts);
        Instant to = from.plusSeconds(86400);
        var adapter = new SqlMetricQueryAdapter(repository, new ObjectMapper(), Clock.fixed(to, ZoneOffset.UTC), Duration.ofMinutes(10));
        var query = new MetricQuery("RUN-011", "gen_ai.client.token.usage", from, to, "1m", Map.of())
                .withGrantedSystemKeys(List.of("native-jiuwen"));
        var result = adapter.query(query);
        assertThat(result.points()).hasSize(600);
        assertThat(result.points().get(0).value()).isEqualTo(0d);
        assertThat(result.points().get(599).value()).isEqualTo(1d);
        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.sourceUpdatedAt()).isEqualTo(from.plusSeconds(599 * 60L));
        assertThat(reads.get()).as("bounded sample reads for 1441 windows, not O(windows*samples)").isLessThan(60000);
        System.out.println("SQL_WINDOW_READ_BUDGET sampleReads=" + reads.get() + " windows=1441 samples=600 points=600");
    }
}
