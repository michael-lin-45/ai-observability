package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricDailyRollup;
import com.observability.repository.MetricDailyRollupRepository;
import com.observability.repository.MetricFactRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** UTC history regressions with persisted facts, the production rollup writer and a cold JPA context. */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class HistoryDailyPersistenceTest {
    private static final Instant MID = Instant.parse("2026-12-10T00:00:00Z");
    private static final Duration DAY = Duration.ofDays(1);
    private static final String ID = "RUN-011";
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Autowired MetricFactRepository facts;
    @Autowired MetricDailyRollupRepository days;
    @Autowired EntityManager em;

    private SqlMetricQueryAdapter port(Clock clock) {
        var port = new SqlMetricQueryAdapter(facts, new ObjectMapper(), clock, Duration.ofDays(7), catalog);
        port.setDailyRollupRepository(days);
        return port;
    }

    private void add(SqlMetricQueryAdapter port, String system, Instant end, double count) {
        port.ingest(MetricObservation.createRaw(ID, catalog.describe(ID).canonicalName(),
                end.minusSeconds(1), end, "5m", count, null, null, null, null, null,
                List.of(), List.of(), Map.of("gen_ai.token.type", "input"), MetricInstrument.COUNTER,
                MetricAggregationTemporality.DELTA, "history-test", MetricDataStatus.FRESH, end)
                .withSystemKey(system));
    }

    private MetricQuery query(Instant from, Instant to, String... systems) {
        return catalog.governQuery(ID, null, from, to, "1d", Map.of()).withGrantedSystemKeys(List.of(systems));
    }

    @Test void lateMidnightReplacesTheOldDayAndKeepsOtherSystemDetail() {
        Clock sealed = Clock.fixed(MID.plusSeconds(60), ZoneOffset.UTC);
        var first = port(sealed);
        add(first, "sys-a", MID.minus(DAY), 900);
        add(first, "sys-a", MID.minusSeconds(1), 1);
        var writer = new MetricDailyRollupService(facts, days, first, sealed, true, 2);
        assertThat(writer.rollupDay(LocalDate.parse("2026-12-09"))).isOne();
        assertThat(days.findAll()).extracting(MetricDailyRollup::getValue).containsExactly(1d);
        var later = port(Clock.offset(sealed, DAY));
        add(later, "sys-a", MID, 2);
        add(later, "sys-a", MID.plusSeconds(1), 4);
        add(later, "sys-b", MID, 8);
        add(later, "sys-other", MID, 999);
        em.flush();
        em.clear();
        var result = later.query(query(MID.minus(DAY), MID.plus(DAY), "sys-a", "sys-b"));
        assertThat(result.points()).extracting(MetricPoint::systemKey).containsExactly("sys-a", "sys-b", "sys-a");
        assertThat(result.points()).extracting(MetricPoint::value).containsExactly(3d, 8d, 4d);
        assertThat(later.query(query(MID.minusSeconds(1), MID.plusSeconds(1), "sys-a")).points())
                .extracting(MetricPoint::value).containsExactly(2d, 4d);
        assertThat(facts.count()).isEqualTo(6);
        assertThat(days.findAll()).extracting(MetricDailyRollup::getValue).containsExactly(1d);
    }

    @Test void expiredWholeDayRemainsVisibleButCannotCertifyAFilteredOrClippedTotal() {
        var row = new MetricDailyRollup();
        row.setRollupKey("retained");
        row.setSystemKey("sys-a");
        row.setMetricId(ID);
        row.setCanonicalName(catalog.describe(ID).canonicalName());
        row.setDayStart(MID.minus(DAY));
        row.setDayEnd(MID);
        row.setInstrument(MetricInstrument.COUNTER);
        row.setTagsJson("{\"gen_ai.token.type\":\"input\"}");
        row.setStatus(MetricDataStatus.FRESH);
        row.setValue(12d);
        row.setLatestObservedAt(MID);
        row.setRolledUpAt(MID.plusSeconds(60));
        days.saveAndFlush(row);
        var reader = port(Clock.fixed(MID.plus(DAY), ZoneOffset.UTC));
        add(reader, "sys-a", MID.plusSeconds(1), 3);
        em.flush();
        em.clear();
        var result = reader.query(query(MID.minus(DAY), MID.plus(DAY), "sys-a"));
        assertThat(result.points()).extracting(MetricPoint::value).containsExactly(12d, 3d);
        assertThat(result.rangeSummary()).isNull();
        var filtered = catalog.governQuery(ID, null, MID.minus(DAY), MID, "1d", Map.of("model", "other"))
                .withGrantedSystemKeys(List.of("sys-a"));
        assertThat(reader.query(filtered).points()).isEmpty();
        assertThat(reader.query(query(MID.minusSeconds(60), MID, "sys-a")).points()).isEmpty();
        assertThat(facts.count()).isOne();
        assertThat(days.count()).isOne();
    }
}
