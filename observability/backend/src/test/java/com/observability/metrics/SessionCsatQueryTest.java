package com.observability.metrics;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SessionCsatQueryTest {
    private static final Instant FROM = Instant.parse("2026-12-02T00:00:00Z");
    private static final Instant TO = FROM.plusSeconds(900);
    private static final String SPRING = "mbank-demo";
    private static final String JIUWEN = "mobile-bank-jiuwen-java";
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Test
    void usesOnlyRatedTerminalSessionsInTheAuthorizedCohort() {
        var sessions = mock(SessionRepository.class);
        when(sessions.findAllByLastActivityBetween(FROM, TO)).thenReturn(List.of(
                session(SPRING, "same-id", "completed", "satisfied", 1),
                session(SPRING, "two", "completed", "neutral", 299),
                session(SPRING, "three", "error", "unsatisfied", 300),
                session(SPRING, "four", "active", "satisfied", 301),
                session(SPRING, "five", "completed", null, 302),
                session(SPRING, "six", "completed", "invalid", 303),
                session(SPRING, "outside", "completed", "satisfied", 900),
                session(JIUWEN, "same-id", "completed", "unsatisfied", 1)));
        var adapter = new SatisfactionFunnelQueryAdapter(
                sessions, catalog, Clock.fixed(TO, ZoneOffset.UTC), Duration.ofHours(1));
        var result = adapter.query(query(SPRING, Map.of()));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("session-csat");
        assertThat(result.points()).extracting(MetricPoint::value).containsExactly(0.5, 0.0);
        assertThat(result.points()).extracting(MetricPoint::count).containsExactly(2.0, 1.0);
        assertThat(result.points()).extracting(MetricPoint::sum).containsExactly(1.0, 0.0);
        assertThat(adapter.query(query(JIUWEN, Map.of())).points()).extracting(MetricPoint::value).containsExactly(0.0);
        assertThat(adapter.query(new MetricQuery(
                "BUS-015", "ai.agent.feedback.csat", FROM, TO, "5m",
                Map.of("agent_id", "unknown"), SPRING, List.of(SPRING))).status())
                .isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test
    void bus015DeclaresOnlySupportedChannelFilterAndRejectsUnsupportedTags() {
        assertThat(catalog.describe("BUS-015").allowedTags()).isEqualTo(Set.of("channel"));
        assertThat(catalog.listCatalog())
                .filteredOn(entry -> "BUS-015".equals(entry.metricId()))
                .singleElement()
                .satisfies(entry -> assertThat(entry.allowedTags()).containsExactly("channel"));
        for (String unsupported : List.of("intent", "modality", "agent_id", "task_type")) {
            assertThatThrownBy(() -> catalog.governQuery(
                    "BUS-015", null, FROM, TO, "5m", Map.of(unsupported, "example")))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        Session appSatisfied = session(SPRING, "app-1", "completed", "satisfied", 10);
        appSatisfied.setChannel("app");
        Session webUnsatisfied = session(SPRING, "web-1", "completed", "unsatisfied", 20);
        webUnsatisfied.setChannel("web");

        var appResult = SessionCsatQuery.evaluate(
                query(SPRING, Map.of("channel", "app")),
                List.of(appSatisfied, webUnsatisfied),
                TO,
                Duration.ofHours(1));
        assertThat(appResult.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(appResult.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(1.0);
            assertThat(point.count()).isEqualTo(1.0);
            assertThat(point.tags()).isEqualTo(Map.of("channel", "app"));
        });
    }

    @Test
    void ratingCoverageCountsUnratedTerminalSessionsButOmitsActiveAndOtherSystems() {
        var query = new MetricQuery("BUS-021", "ai.agent.feedback.session.rating.coverage.rate",
                FROM, TO, "5m", Map.of(), SPRING, List.of(SPRING));
        var result = SessionCsatQuery.evaluate(query, List.of(
                        session(SPRING, "one", "completed", "neutral", 31),
                        session(SPRING, "two", "error", null, 32),
                        session(SPRING, "three", "active", "satisfied", 33),
                        session(JIUWEN, "foreign", "completed", "satisfied", 34)),
                TO, Duration.ofHours(1));
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(2.0);
            assertThat(point.sum()).isEqualTo(1.0);
            assertThat(point.value()).isEqualTo(0.5);
        });
    }

    @Test
    void neverTreatsMissingRatingAsAZeroAndPreservesMeasurementTime() {
        var selected = query(SPRING, Map.of("channel", "app"));
        var closed = session(SPRING, "one", "completed", "satisfied", 50);
        closed.setChannel("app");
        var now = TO.plusSeconds(600);
        var result = SessionCsatQuery.evaluate(selected, List.of(closed), now, Duration.ofMinutes(10));
        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.sourceUpdatedAt()).isEqualTo(FROM.plusSeconds(50));
        assertThat(SessionCsatQuery.evaluate(selected, List.of(), now, Duration.ofMinutes(10)).status())
                .isEqualTo(MetricDataStatus.NO_DATA);
    }

    private MetricQuery query(String system, Map<String, String> tags) {
        return catalog.governQuery("BUS-015", null, FROM, TO, "5m", tags)
                .withSystemKey(system).withGrantedSystemKeys(List.of(system));
    }

    private static Session session(String system, String id, String status, String rating, long seconds) {
        var row = new Session();
        row.setSystemKey(system);
        row.setProducer("fixture-" + system);
        row.setSessionId(id);
        row.setStatus(status);
        row.setEndTime(FROM.plusSeconds(seconds));
        row.setSatisfactionRating(rating);
        return row;
    }
}
