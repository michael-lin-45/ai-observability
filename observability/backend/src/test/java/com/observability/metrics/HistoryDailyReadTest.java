package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricDailyRollup;
import com.observability.model.MetricFact;
import com.observability.repository.MetricDailyRollupRepository;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** History-only regression against the public SQL port. Repositories emulate inclusive BETWEEN. */
class HistoryDailyReadTest {
    private static final Instant D = Instant.parse("2026-12-10T00:00:00Z");
    private static final Duration DAY = Duration.ofDays(1);
    private static final String ID = "RUN-011";
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final String name = catalog.describe(ID).canonicalName();
    private final List<MetricFact> facts = new ArrayList<>();
    private final List<MetricDailyRollup> days = new ArrayList<>();
    private final SqlMetricQueryAdapter port = new SqlMetricQueryAdapter(repository(MetricFactRepository.class),
            new ObjectMapper(), Clock.fixed(D.plus(DAY), ZoneOffset.UTC), Duration.ofDays(7), catalog);

    @SuppressWarnings("unchecked")
    private <T> T repository(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (!method.getName().startsWith("findByMetricIdAndSystemKeyInAnd")) {
                throw new AssertionError(method.getName());
            }
            Collection<String> systems = (Collection<String>) args[1];
            Instant from = (Instant) args[2], to = (Instant) args[3];
            if (type == MetricFactRepository.class) {
                return facts.stream().filter(f -> systems.contains(f.getSystemKey())
                        && !f.getWindowEnd().isBefore(from) && !f.getWindowEnd().isAfter(to)).toList();
            }
            return days.stream().filter(d -> systems.contains(d.getSystemKey())
                    && !d.getDayEnd().isBefore(from) && !d.getDayEnd().isAfter(to)).toList();
        });
    }

    private MetricQueryResult read(Instant from, Instant to, String... systems) {
        port.setDailyRollupRepository(repository(MetricDailyRollupRepository.class));
        return port.query(catalog.governQuery(ID, null, from, to, "1d", Map.of())
                .withGrantedSystemKeys(List.of(systems)));
    }

    private void raw(String system, Instant at, double value) {
        MetricFact f = new MetricFact();
        f.setSystemKey(system);
        f.setCanonicalName(name);
        f.setMetricId(ID);
        f.setTagsJson("{\"gen_ai.token.type\":\"input\"}");
        f.setWindowStart(at.minusSeconds(1));
        f.setWindowEnd(at);
        f.setInstrument(MetricInstrument.COUNTER);
        f.setTemporality(MetricAggregationTemporality.DELTA);
        f.setObservedAt(at);
        f.setIngestedAt(D.plusSeconds(60));
        f.setStatus(MetricDataStatus.FRESH);
        f.setValue(value);
        facts.add(f);
    }

    private void day(String system, Instant end, double value) {
        MetricDailyRollup d = new MetricDailyRollup();
        d.setMetricId(ID);
        d.setSystemKey(system);
        d.setCanonicalName(name);
        d.setTagsJson("{\"gen_ai.token.type\":\"input\"}");
        d.setDayStart(end.minus(DAY));
        d.setDayEnd(end);
        d.setInstrument(MetricInstrument.COUNTER);
        d.setStatus(MetricDataStatus.FRESH);
        d.setRolledUpAt(end);
        d.setLatestObservedAt(end);
        d.setValue(value);
        days.add(d);
    }

    @Test void doesNotSuppressAnotherAuthorizedSystemOrReportAnAbsentOneAsFresh() {
        day("sys-a", D, 12);
        raw("sys-b", D, 3);
        var r = read(D.minus(DAY), D, "sys-a", "sys-b", "sys-c");
        assertThat(r.points()).extracting(MetricPoint::value).containsExactlyInAnyOrder(12d, 3d);
        assertThat(r.sourceStates().get("sys-c")).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(r.rangeSummary()).isNull();
        assertThat(read(D.minus(DAY), D, "sys-b").points()).extracting(MetricPoint::value).containsExactly(3d);
    }

    @Test void excludesLeftDayAndRecomputesLateFactsWithoutDoublingMidnight() {
        day("sys-a", D.minus(DAY), 900);
        day("sys-a", D, 1);
        raw("sys-a", D.minus(DAY), 900);
        raw("sys-a", D.minusSeconds(1), 1);
        raw("sys-a", D, 2);
        raw("sys-a", D.plusSeconds(1), 4);
        assertThat(read(D.minus(DAY), D.plus(DAY), "sys-a").points())
                .extracting(MetricPoint::value).containsExactly(3d, 4d);
    }

    @Test void clipsBothEdgesAndNeverUsesAFullDayForAPartialSlice() {
        day("sys-a", D, 100);
        raw("sys-a", D.minusSeconds(2), 97);
        raw("sys-a", D.minusSeconds(1), 1);
        raw("sys-a", D, 2);
        raw("sys-a", D.plusSeconds(1), 4);
        raw("sys-a", D.plusSeconds(2), 8);
        assertThat(read(D.minusSeconds(2), D.plusSeconds(1), "sys-a").points())
                .extracting(MetricPoint::value).containsExactly(3d, 4d);
    }

    @Test void retainedWholeDayAndNewDetailAreExclusiveAndNotCertifiedAsExact() {
        day("sys-a", D, 12);
        raw("sys-a", D.minusSeconds(60), 5);
        facts.get(0).setIngestedAt(D.minusSeconds(30));
        raw("sys-a", D.plusSeconds(1), 3);
        var r = read(D.minus(DAY), D.plus(DAY), "sys-a");
        assertThat(r.points()).extracting(MetricPoint::value).containsExactly(12d, 3d);
        assertThat(r.rangeSummary()).isNull();
        assertThat(read(D.minusSeconds(30), D, "sys-a").points()).isEmpty();
        assertThat(read(D.minus(DAY), D).points()).isEmpty();
    }

    @Test void weekBoundaryDoesNotConsumePredecessorTwice() {
        Instant start = D.minus(DAY.multipliedBy(7));
        raw("sys-a", start, 99);
        raw("sys-a", D, 2);
        raw("sys-a", D.plusSeconds(1), 4);
        assertThat(read(start, D.plus(DAY), "sys-a").points())
                .extracting(MetricPoint::value).containsExactly(2d, 4d);
    }
}
