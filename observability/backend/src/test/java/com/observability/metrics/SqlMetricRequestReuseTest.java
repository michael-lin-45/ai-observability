package com.observability.metrics;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.MetricFactRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real H2/JSON budgets: fail if queries reread systems or decode overlapping samples repeatedly. */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.show-sql=false", "logging.level.org.hibernate.SQL=OFF"
})
class SqlMetricRequestReuseTest {
    private static final Instant AT = Instant.parse("2026-10-12T00:00:00Z");
    @Autowired MetricFactRepository repository;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory factory;

    @Test
    void authorizedSystemsShareOnePhysicalReadButNeverShareValuesOrCoverage() {
        var adapter = adapter(new ObjectMapper());
        ingestCounter(adapter, "reuse-a", 100d, AT, "a");
        ingestCounter(adapter, "reuse-b", 200d, AT, "b");
        ingestCounter(adapter, "reuse-ungranted", 900d, AT, "secret");
        entityManager.clear();
        var stats = statistics(); stats.clear();
        var result = adapter.query(query("RUN-011", "gen_ai.client.token.usage", AT, AT)
                .withGrantedSystemKeys(List.of("reuse-a", "reuse-b", "reuse-empty")));
        assertThat(result.points()).extracting(MetricPoint::value).containsExactlyInAnyOrder(100d, 200d);
        assertThat(result.points()).extracting(MetricPoint::systemKey).containsExactlyInAnyOrder("reuse-a", "reuse-b");
        assertThat(result.sourceStates()).containsEntry("reuse-a", MetricDataStatus.FRESH)
                .containsEntry("reuse-b", MetricDataStatus.FRESH).containsEntry("reuse-empty", MetricDataStatus.NO_DATA);
        System.out.println("SQL_REQUEST_READ_BUDGET selects=" + stats.getPrepareStatementCount() + " systems=3");
        assertThat(stats.getPrepareStatementCount()).as("one authorized physical read per metric query").isEqualTo(1L);
    }

    @Test
    void overlappingHistogramWindowsDecodeEachFactOnceAndNextQueryDoesNotReuseIt() {
        var mapper = new CountingMapper();
        var adapter = adapter(mapper);
        for (int i = 0; i < 30; i++) {
            Instant end = AT.plusSeconds(i * 60L);
            adapter.ingest(MetricObservation.createRaw("RUN-005", "gen_ai.client.operation.duration",
                    AT.minusSeconds(60), end, "raw", null, (double) i, i * 10d,
                    null, null, null, List.of((long) i, 0L), List.of(10d), Map.of("model", "reuse-model"),
                    MetricInstrument.TIMER, MetricAggregationTemporality.CUMULATIVE,
                    "otlp", MetricDataStatus.FRESH, end).withSystemKey("reuse-histogram").withSourceSeriesKey("a".repeat(64)));
        }
        entityManager.clear();
        var target = query("RUN-005", "gen_ai.client.operation.duration", AT, AT.plusSeconds(29 * 60L))
                .withGrantedSystemKeys(List.of("reuse-histogram"));
        mapper.reads = 0;
        var first = adapter.query(target);
        int firstReads = mapper.reads;
        var last = first.points().get(first.points().size() - 1);
        assertThat(last.count()).isEqualTo(5d);
        assertThat(last.sum()).isEqualTo(50d);
        assertThat(last.value()).isEqualTo(10d);
        assertThat(last.p95()).isEqualTo(9.5d);
        System.out.println("SQL_REQUEST_JSON_BUDGET decodes=" + firstReads + " facts=30 fields=3");
        assertThat(firstReads).as("tags, bounds and buckets decoded at most once per fact per query").isLessThanOrEqualTo(90);
        assertThat(firstReads).isGreaterThanOrEqualTo(60);
        mapper.reads = 0;
        var second = adapter.query(target);
        assertThat(second).isEqualTo(first);
        assertThat(mapper.reads).as("request-local only: next query decodes anew").isEqualTo(firstReads);
    }

    @Test
    void emptyGrantDoesNotReadAnyFacts() {
        var stats = statistics(); stats.clear();
        var result = adapter(new ObjectMapper()).query(query("RUN-011", "gen_ai.client.token.usage", AT, AT)
                .withGrantedSystemKeys(List.of()));
        assertThat(result.points()).isEmpty();
        assertThat(stats.getPrepareStatementCount()).isZero();
    }

    @Test
    void unknownMetricIsRejectedBeforeThePhysicalRead() {
        var adapter = adapter(new ObjectMapper());
        var stats = statistics(); stats.clear();
        assertThatThrownBy(() -> adapter.query(query("UNKNOWN-METRIC", "unknown.metric", AT, AT)
                .withGrantedSystemKeys(List.of("reuse-a"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown metric ID");
        assertThat(stats.getPrepareStatementCount()).as("invalid catalog identity must not touch storage").isZero();
    }

    private SqlMetricQueryAdapter adapter(ObjectMapper mapper) {
        return new SqlMetricQueryAdapter(repository, mapper,
                Clock.fixed(AT, ZoneOffset.UTC), Duration.ofHours(1));
    }
    private static MetricQuery query(String id, String name, Instant from, Instant to) {
        return new MetricQuery(id, name, from, to, "5m", Map.of());
    }
    private static void ingestCounter(SqlMetricQueryAdapter adapter, String system, double value, Instant end, String source) {
        adapter.ingest(MetricObservation.createRaw("RUN-011", "gen_ai.client.token.usage", end.minusSeconds(60), end,
                "raw", value, null, null, null, null, null, List.of(), List.of(), Map.of(),
                MetricInstrument.COUNTER, MetricAggregationTemporality.DELTA, "otlp", MetricDataStatus.FRESH, end)
                .withSystemKey(system).withSourceSeriesKey("a".repeat(64)));
    }
    private Statistics statistics() { return factory.unwrap(SessionFactory.class).getStatistics(); }
    private static class CountingMapper extends ObjectMapper {
        int reads;
        @Override public <T> T readValue(String json, TypeReference<T> type) throws JsonProcessingException {
            reads++;
            return super.readValue(json, type);
        }
    }
}
