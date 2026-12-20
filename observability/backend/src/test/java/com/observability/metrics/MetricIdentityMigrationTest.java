package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricIdentityMigrationTest {

    private static final Instant AT = Instant.parse("2026-08-30T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(AT, ZoneOffset.UTC);
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Autowired
    private MetricFactRepository repository;

    @Test
    void historicalCanonicalNameRemainsReadableAndDualWriteIsDeduplicated() {
        SqlMetricQueryAdapter sql = adapter();
        sql.ingest(gauge(
                "GOV-001", "ai.agent.security.intercept.count", 7.0,
                AT, "otlp", Map.of("policy_category", "prompt")));
        MetricQuery query = catalog.governQuery(
                "GOV-001", null, AT, AT, "5m", Map.of("policy_category", "prompt")).withGrantedSystemKeys(java.util.List.of("mbank-demo"));

        assertThat(sql.query(query).points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(7.0);

        sql.ingest(gauge(
                "GOV-001", "ai.agent.security.policy.trigger.count", 7.0,
                AT, "otlp", Map.of("policy_category", "prompt")));

        assertThat(sql.query(query).points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(7.0);
    }

    @Test
    void canonicalFractionIsNeverConvertedToDisplayPercentInTheAdapter() {
        SqlMetricQueryAdapter sql = adapter();
        sql.ingest(gauge(
                "BUS-003", "ai.agent.fallback_or_chitchat.rate", 0.013,
                AT, "business-event", Map.of()));
        MetricQuery query = catalog.governQuery("BUS-003", null, AT, AT, "5m", Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo"));

        assertThat(sql.query(query).points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(0.013);
    }

    @Test
    void sourceTimestampDrivesStaleness() {
        SqlMetricQueryAdapter sql = adapter();
        sql.ingest(gauge(
                "RUN-002", "ai.agent.turn.server.duration", 420.0,
                AT.minus(Duration.ofMinutes(11)), "otlp", Map.of()));
        MetricQuery query = catalog.governQuery("RUN-002", null, AT, AT, "5m", Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo"));

        MetricQueryResult result = sql.query(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.sourceUpdatedAt()).isEqualTo(AT.minus(Duration.ofMinutes(11)));
        assertThat(result.freshnessSeconds()).isEqualTo(660);
    }

    @Test
    void waitingExternalMetricNeverQueriesOnlineConfidenceSeries() {
        AtomicBoolean clientCalled = new AtomicBoolean(false);
        PrometheusMetricQueryAdapter prometheus = new PrometheusMetricQueryAdapter(
                (promql, from, to, step) -> {
                    clientCalled.set(true);
                    return List.of();
                }, CLOCK, Duration.ofMinutes(10), catalog);
        MetricQuery query = catalog.governQuery("QLT-003", null, AT.minusSeconds(300), AT, "5m", Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo"));

        MetricQueryResult result = prometheus.query(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.WAITING_EXTERNAL);
        assertThat(result.points()).isEmpty();
        assertThat(clientCalled).isFalse();
    }

    private SqlMetricQueryAdapter adapter() {
        return new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10), catalog);
    }

    private static MetricObservation gauge(
            String metricId,
            String canonicalName,
            double value,
            Instant observedAt,
            String source,
            Map<String, String> tags) {
        return MetricObservation.createRaw(
                metricId, canonicalName, AT.minusSeconds(300), AT, "5m",
                value, null, null, null, null, null,
                List.of(), List.of(), tags,
                MetricInstrument.GAUGE, MetricAggregationTemporality.DELTA,
                source, MetricDataStatus.FRESH, observedAt).withSystemKey("mbank-demo");
    }
}
