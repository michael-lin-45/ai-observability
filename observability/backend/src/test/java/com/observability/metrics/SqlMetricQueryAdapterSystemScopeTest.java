package com.observability.metrics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.MetricFactRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The SQL metric read restricts the database predicate to the server-resolved system range, so what a
 * caller may see no longer depends on what the caller chose to send (ruling R-41, invariant I-14).
 * The fixtures deliberately seed a third system that no grant mentions: a grant equal to the whole
 * estate would never detect a leak.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class SqlMetricQueryAdapterSystemScopeTest {

    private static final Instant POINT_TIME = Instant.parse("2026-09-30T10:04:00Z");
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-09-30T10:05:00Z"), ZoneOffset.UTC);
    private static final String GRANTED_A = "mbank-demo";
    private static final String GRANTED_B = "openjiuwen-core";
    private static final String UNGRANTED = "ghost-tenant";

    @Autowired
    private MetricFactRepository repository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private SqlMetricQueryAdapter adapter;

    @BeforeEach
    void seedOneFactPerSystem() {
        adapter = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        assertThat(repository.count()).isZero();
        ingest(GRANTED_A, 100.0);
        ingest(GRANTED_B, 200.0);
        ingest(UNGRANTED, 900.0);
        assertThat(repository.count()).isEqualTo(3);
    }

    @Test
    void anOmittedSystemKeyReadsEveryGrantedSystemAndAttributesEachPoint() {
        MetricQueryResult result = adapter.query(query(List.of(GRANTED_A, GRANTED_B), null));

        assertThat(result.points()).hasSize(2);
        assertThat(result.points()).extracting(MetricPoint::systemKey)
                .containsExactlyInAnyOrder(GRANTED_A, GRANTED_B);
        assertThat(result.points()).extracting(MetricPoint::value)
                .containsExactlyInAnyOrder(100.0, 200.0);
    }

    @Test
    void aPartialGrantNeverLeaksTheValuesOfTheUngantedSystem() {
        MetricQueryResult single = adapter.query(query(List.of(GRANTED_B), null));

        assertThat(single.points()).singleElement().satisfies(point -> {
            assertThat(point.systemKey()).isEqualTo(GRANTED_B);
            assertThat(point.value()).isEqualTo(200.0);
        });
        assertThat(single.status()).isEqualTo(MetricDataStatus.FRESH);

        MetricQueryResult both = adapter.query(query(List.of(GRANTED_A, GRANTED_B), null));
        assertThat(both.points()).extracting(MetricPoint::value).doesNotContain(900.0);
        assertThat(both.points()).extracting(MetricPoint::systemKey).doesNotContain(UNGRANTED);
    }

    @Test
    void anEmptyGrantShortCircuitsWithoutTouchingTheDatabase() {
        Statistics statistics = statistics();
        statistics.clear();

        MetricQueryResult result = adapter.query(query(List.of(), null));

        assertThat(result.points()).isEmpty();
        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.source()).isEqualTo("sql-scope-denied");
        assertThat(statistics.getPrepareStatementCount()).isZero();
    }

    @Test
    void aQueryCarryingNoResolvedGrantIsRefusedInsteadOfReadingEverySystem() {
        MetricQuery unscoped = new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration",
                POINT_TIME, POINT_TIME, "5m", Map.of());

        assertThatThrownBy(() -> adapter.query(unscoped))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("system scope");
        assertThatThrownBy(() -> adapter.query(unscoped.withSystemKey(UNGRANTED)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("system scope");
    }

    @Test
    void anExplicitSystemKeyNarrowsTheRange() {
        MetricQueryResult result = adapter.query(query(List.of(GRANTED_A, GRANTED_B), GRANTED_A));

        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.systemKey()).isEqualTo(GRANTED_A);
            assertThat(point.value()).isEqualTo(100.0);
        });
    }

    @Test
    void anExplicitSystemKeyOutsideTheGrantIsRefusedRatherThanWidening() {
        assertThatThrownBy(() -> adapter.query(query(List.of(GRANTED_A), UNGRANTED)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("SYSTEM_SCOPE_FORBIDDEN");
    }

    @Test
    void theRagDerivedProjectionHonoursTheSameRange() {
        Instant observed = POINT_TIME.minusSeconds(120);
        assertThat(adapter.ingest(ragHitObservation(observed, 2, 2).withSystemKey(GRANTED_A)))
                .isEqualTo(MetricIngestResult.INSERTED);
        assertThat(adapter.ingest(ragHitObservation(observed, 4, 0).withSystemKey(UNGRANTED)))
                .isEqualTo(MetricIngestResult.INSERTED);

        MetricQueryResult result = adapter.query(new MetricQuery(
                RagHitRateProjection.DERIVED_METRIC_ID,
                RagHitRateProjection.DERIVED_CANONICAL_NAME,
                POINT_TIME, POINT_TIME, "5m", Map.of())
                .withGrantedSystemKeys(List.of(GRANTED_A)));

        // Only the granted system's samples may enter the ratio: the ungranted zero-hit batch would
        // otherwise move the empty-result rate from 0.0 to 0.66 and leak another tenant's volume.
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isZero();
            assertThat(point.count()).isEqualTo(2.0);
        });
    }

    private MetricQuery query(List<String> granted, String systemKey) {
        MetricQuery query = new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration",
                POINT_TIME, POINT_TIME, "5m", Map.of());
        if (systemKey != null) {
            query = query.withSystemKey(systemKey);
        }
        return query.withGrantedSystemKeys(granted);
    }

    private void ingest(String systemKey, double value) {
        assertThat(adapter.ingest(gaugeObservation(systemKey, value)))
                .isEqualTo(MetricIngestResult.INSERTED);
    }

    private MetricObservation gaugeObservation(String systemKey, double value) {
        return MetricObservation.create(
                "RUN-005", "gen_ai.client.operation.duration",
                POINT_TIME.minusSeconds(300), POINT_TIME, "5m",
                value, null, null, null, null, null,
                Map.of(), "otlp", MetricDataStatus.FRESH, POINT_TIME)
                .withSystemKey(systemKey);
    }

    private MetricObservation ragHitObservation(Instant time, double count, double sum) {
        return MetricObservation.createRaw(
                RagHitRateProjection.RAW_METRIC_ID, RagHitRateProjection.RAW_CANONICAL_NAME,
                time.minusSeconds(60), time, "raw", count == 0 ? 0.0 : sum / count, count, sum,
                null, null, null, List.of(), List.of(),
                Map.of("collection", "demo-product-catalog-v1"),
                MetricInstrument.DISTRIBUTION_SUMMARY, MetricAggregationTemporality.DELTA,
                "otlp", MetricDataStatus.FRESH, time);
    }

    private Statistics statistics() {
        return entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    }
}
