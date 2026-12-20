package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.ClientTimingEventWriter;
import com.observability.dto.BusinessEventIngestRequest;
import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.MetricFactRepository;
import com.observability.service.BusinessEventMetricProjector;
import com.observability.service.BusinessEventService;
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

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class BusinessEventMetricQueryIntegrationTest {

    private static final Instant OBSERVED_AT = Instant.parse("2026-08-31T01:00:00Z");

    @Autowired
    private MetricFactRepository repository;
    @Autowired
    private BusinessEventRepository events;

    @Test
    void realClientTerminalTimingIsQueryableAsFreshRun001() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SqlMetricQueryAdapter adapter = new SqlMetricQueryAdapter(
                repository,
                new ObjectMapper(),
                Clock.fixed(OBSERVED_AT.plusSeconds(30), ZoneOffset.UTC),
                Duration.ofMinutes(10),
                catalog);
        BusinessEventMetricProjector projector = new BusinessEventMetricProjector(adapter, catalog);

        BusinessEvent event = new BusinessEvent();
        event.setSystemKey("mbank-demo");
        event.setEventId("client-turn-1");
        event.setEventType("mbank_turn_client_timing");
        event.setAgent("bankAssistant");
        event.setChannel("app");
        event.setCreatedAt(OBSERVED_AT);
        event.setDurationMs(321L);
        event.setResult("completed");
        event.setEndpoint("/api/bank/chat");
        event.setAppVersion("0.1.0");
        projector.project(event);

        for (long hours : new long[]{6, 24}) {
            var query = catalog.governQuery("RUN-001", null,
                    OBSERVED_AT.minus(Duration.ofHours(hours)), OBSERVED_AT, "5m", Map.of())
                    .withGrantedSystemKeys(java.util.List.of("mbank-demo", "mobile-bank-jiuwen-java"));

            MetricQueryResult spring = adapter.query(query.withSystemKey("mbank-demo"));
            assertThat(spring.status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(spring.source()).isEqualTo("sql");
            assertThat(spring.sourceUpdatedAt()).isEqualTo(OBSERVED_AT);
            assertThat(spring.points()).singleElement().satisfies(point -> {
                assertThat(point.count()).isEqualTo(1.0);
                assertThat(point.sum()).isEqualTo(321.0);
            });

            MetricQueryResult jiuwen = adapter.query(query.withSystemKey("mobile-bank-jiuwen-java"));
            assertThat(jiuwen.status()).isEqualTo(MetricDataStatus.NO_DATA);
            assertThat(jiuwen.points()).isEmpty();
        }
        MetricQueryResult run025 = adapter.query(catalog.governQuery(
                "RUN-025",
                null,
                OBSERVED_AT.minusSeconds(300),
                OBSERVED_AT,
                "5m",
                Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        // RUN-025 reuses the same client terminal boundary, so one event persists two facts.
        assertThat(repository.count()).isEqualTo(2L);
        assertThat(run025.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(run025.source()).isEqualTo("sql");
        assertThat(run025.points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(1.0);
            assertThat(point.sum()).isEqualTo(321.0);
        });
    }

    @Test
    void distinctClientEventsAtTheSameTimestampBothContribute() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SqlMetricQueryAdapter adapter = new SqlMetricQueryAdapter(
                repository,
                new ObjectMapper(),
                Clock.fixed(OBSERVED_AT.plusSeconds(30), ZoneOffset.UTC),
                Duration.ofMinutes(10),
                catalog);
        BusinessEventMetricProjector projector = new BusinessEventMetricProjector(adapter, catalog);

        projector.project(clientTiming("client-turn-1", 321L));
        projector.project(clientTiming("client-turn-2", 321L));

        MetricQueryResult run001 = adapter.query(catalog.governQuery(
                "RUN-001",
                null,
                OBSERVED_AT.minusSeconds(300),
                OBSERVED_AT,
                "5m",
                Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo")));
        MetricQueryResult run025 = adapter.query(catalog.governQuery(
                "RUN-025",
                null,
                OBSERVED_AT.minusSeconds(300),
                OBSERVED_AT,
                "5m",
                Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(repository.count()).isEqualTo(4L);
        assertThat(run001.points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(2.0);
            assertThat(point.sum()).isEqualTo(642.0);
        });
        assertThat(run025.points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(2.0);
            assertThat(point.sum()).isEqualTo(642.0);
        });
    }

    @Test
    void admittedTimingsStayInTheirOwningSystemsAcrossBothWindows() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SqlMetricQueryAdapter adapter = new SqlMetricQueryAdapter(repository, new ObjectMapper(),
                Clock.fixed(OBSERVED_AT.plusSeconds(30), ZoneOffset.UTC), Duration.ofMinutes(10), catalog);
        ClientTimingEventWriter writer = new ClientTimingEventWriter(events,
                new BusinessEventMetricProjector(adapter, catalog));
        Map<String, Long> durations = Map.of("mbank-demo", 321L, "mobile-bank-jiuwen-java", 654L);
        durations.forEach((system, duration) -> {
            String producer = system.equals("mbank-demo") ? "mobile-ai-demo" : "mobile-bank-jiuwen-java-workflow";
            var turn = new ClientTimingEventWriter.VerifiedTurn(system, producer, "same-session", "same-turn", null);
            var first = writer.write(turn, duration, OBSERVED_AT);
            assertThat(first.replay()).isFalse();
            assertThat(writer.write(turn, duration, OBSERVED_AT.plusSeconds(1)))
                    .isEqualTo(new ClientTimingEventWriter.Receipt(first.eventId(), true));
            assertThatThrownBy(() -> writer.write(turn, duration + 1, OBSERVED_AT.plusSeconds(1)))
                    .isInstanceOf(ClientTimingEventWriter.ConflictingTiming.class);
            assertThat(events.findByEventId(first.eventId())).hasValueSatisfying(event -> {
                assertThat(event.getSystemKey()).isEqualTo(system);
                assertThat(event.getProducer()).isEqualTo(producer);
                assertThat(event.getSessionId()).isEqualTo(turn.sessionId());
                assertThat(event.getTurnId()).isEqualTo(turn.turnId());
                assertThat(event.getDurationMs()).isEqualTo(duration);
            });
        });

        assertThat(events.count()).isEqualTo(2);
        assertThat(repository.count()).isEqualTo(4);
        for (long hours : new long[]{6, 24}) {
            var query = catalog.governQuery("RUN-001", null,
                    OBSERVED_AT.minus(Duration.ofHours(hours)), OBSERVED_AT, "5m", Map.of())
                    .withGrantedSystemKeys(java.util.List.copyOf(durations.keySet()));
            durations.forEach((system, duration) -> {
                var result = adapter.query(query.withSystemKey(system));
                assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
                assertThat(result.points()).singleElement().satisfies(point -> {
                    assertThat(point.systemKey()).isEqualTo(system);
                    assertThat(point.count()).isEqualTo(1.0);
                    assertThat(point.sum()).isEqualTo(duration.doubleValue());
                });
            });
        }
    }

    @Test
    void demoPageViewsKeepUserAndRetrySemanticsInEachSystem() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        var sql = new SqlMetricQueryAdapter(repository, new ObjectMapper(), Clock.systemUTC(),
                Duration.ofMinutes(10), catalog);
        var service = new BusinessEventService(events, new BusinessEventMetricProjector(sql, catalog));
        Map<String, String> owners = Map.of("mbank-demo", "mobile-ai-bank-agent",
                "mobile-bank-jiuwen-java", "mobile-bank-jiuwen-java-workflow");
        for (var owner : owners.entrySet()) {
            var initial = pageVisit(owner, "visit-1", "user_042", "chat");
            assertThat(service.ingestScopedPageView(initial)).isTrue();
            assertThat(service.ingestScopedPageView(initial)).isFalse();
            assertThat(service.ingestScopedPageView(pageVisit(owner, "visit-2", "user_042", "wealth"))).isTrue();
            if (owner.getKey().equals("mbank-demo")) {
                assertThat(service.ingestScopedPageView(pageVisit(owner, "visit-3", "michael_817", "chat"))).isTrue();
            }
        }

        Instant to = Instant.now().plusSeconds(1);
        owners.forEach((system, producer) -> {
            List<String> granted = List.copyOf(owners.keySet());
            var uvQuery = catalog.governQuery("USG-001", null, to.minusSeconds(300), to, "5m", Map.of())
                    .withSystemKey(system).withGrantedSystemKeys(granted);
            var pvQuery = catalog.governQuery("USG-002", null, to.minusSeconds(300), to, "5m", Map.of())
                    .withSystemKey(system).withGrantedSystemKeys(granted);
            var uv = BusinessEventFunnelQuery.evaluate(uvQuery, events.findAll(), to, Duration.ofMinutes(10));
            var pv = sql.query(pvQuery);
            boolean spring = system.equals("mbank-demo");
            assertThat(uv.points()).last().extracting(MetricPoint::value).isEqualTo(spring ? 2.0 : 1.0);
            assertThat(pv.points()).extracting(MetricPoint::value).contains(spring ? 3.0 : 2.0);
        });
        assertThat(events.count()).isEqualTo(5);
        assertThat(repository.count()).isEqualTo(5);
    }

    @Test
    void admittedQuestionsJoinTheCorrectVisitAndDoNotDoubleCountUsG003() {
        String system = "mbank-demo";
        var owner = Map.entry(system, "mobile-ai-bank-agent");
        var catalog = new BackendMetricCatalog();
        var sql = new SqlMetricQueryAdapter(repository, new ObjectMapper(), Clock.systemUTC(),
                Duration.ofMinutes(10), catalog);
        var service = new BusinessEventService(events, new BusinessEventMetricProjector(sql, catalog));
        service.ingestScopedPageView(pageVisit(owner, "visit-one", "user_042", "chat"));
        var other = pageVisit(owner, "visit-two", "user_817", "chat");
        other.setSessionId("other-session");
        service.ingestScopedPageView(other);

        var question = pageVisit(owner, "question", "user_042", "chat");
        question.setEventType("mbank_question_submit");
        question.setTurnId("turn-a");
        assertThat(service.ingestScopedQuestion(question)).isTrue();
        assertThat(service.ingestScopedQuestion(question)).isFalse();
        question.setTurnId("turn-b");
        assertThat(service.ingestScopedQuestion(question)).isTrue();
        question.setUserId("user_817");
        question.setTurnId("turn-other-user");
        assertThatThrownBy(() -> service.ingestScopedQuestion(question))
                .isInstanceOf(BusinessEventService.UnattributedDemoTurn.class);
        question.setEventType("mbank_turn_outcome");
        question.setResult("completed");
        assertThatThrownBy(() -> service.ingestScopedOutcome(question))
                .isInstanceOf(BusinessEventService.UnattributedDemoTurn.class);
        question.setUserId("user_042");
        question.setTurnId("turn-a");
        assertThat(service.ingestScopedOutcome(question)).isTrue();
        assertThat(service.ingestScopedOutcome(question)).isFalse();
        question.setTurnId("turn-b");
        question.setResult("fallback");
        question.setOutcomeReason("OUT_OF_SCOPE");
        assertThat(service.ingestScopedOutcome(question)).isTrue();

        Instant to = Instant.now().plusSeconds(1);
        for (var expected : Map.of("USG-006", 0.5, "USG-017", 2.0, "USG-014", 1.0,
                "BUS-002", 1.0, "BUS-003", 0.5, "QLT-027", 0.5).entrySet()) {
            var query = catalog.governQuery(expected.getKey(), null, to.minusSeconds(300), to, "5m", Map.of())
                    .withSystemKey(system).withGrantedSystemKeys(List.of(system));
            var result = BusinessEventFunnelQuery.evaluate(query, events.findAll(), to, Duration.ofMinutes(10));
            assertThat(result.points()).last().extracting(MetricPoint::value).isEqualTo(expected.getValue());
        }
        assertThat(repository.count()).isEqualTo(2);
        assertThat(events.count()).isEqualTo(8);
    }

    @Test
    void visibleSuggestionAndClientStopRequireAnAttributedSession() {
        String system = "mobile-bank-jiuwen-java";
        var owner = Map.entry(system, "mobile-bank-jiuwen-java-workflow");
        var catalog = new BackendMetricCatalog();
        var sql = new SqlMetricQueryAdapter(repository, new ObjectMapper(), Clock.systemUTC(),
                Duration.ofMinutes(10), catalog);
        var service = new BusinessEventService(events, new BusinessEventMetricProjector(sql, catalog));
        service.ingestScopedPageView(pageVisit(owner, "visit", "user_042", "chat"));
        var stopped = pageVisit(owner, "interrupt", "user_042", "chat");
        stopped.setEventType("mbank_session_interrupted");
        assertThatThrownBy(() -> service.ingestScopedSessionInterruption(stopped))
                .isInstanceOf(BusinessEventService.UnattributedDemoTurn.class);

        var impression = pageVisit(owner, "impression", "user_042", "chat");
        impression.setEventType("mbank_suggestion_impression");
        impression.setExposureId("exposure-a");
        impression.setSuggestionId("prompt-home-0");
        assertThat(service.ingestScopedSuggestionImpression(impression)).isTrue();
        assertThat(service.ingestScopedSuggestionImpression(impression)).isFalse();

        var question = pageVisit(owner, "question", "user_042", "chat");
        question.setEventType("mbank_question_submit");
        question.setTurnId("turn-a");
        question.setExposureId("exposure-a");
        question.setSuggestionId("prompt-home-0");
        assertThat(service.ingestScopedQuestion(question)).isTrue();
        assertThat(service.ingestScopedQuestion(question)).isFalse();
        question.setTurnId("turn-b");
        question.setSuggestionId("prompt-home-1");
        assertThat(service.ingestScopedQuestion(question)).isTrue();

        stopped.setUserId("user_111");
        assertThatThrownBy(() -> service.ingestScopedSessionInterruption(stopped))
                .isInstanceOf(BusinessEventService.UnattributedDemoTurn.class);
        stopped.setUserId("user_042");
        assertThat(service.ingestScopedSessionInterruption(stopped)).isTrue();
        assertThat(service.ingestScopedSessionInterruption(stopped)).isFalse();
        question.setEventType("mbank_turn_outcome");
        question.setResult("completed");
        assertThat(service.ingestScopedOutcome(question)).isTrue();

        Instant to = Instant.now().plusSeconds(1);
        for (var expected : Map.of("BUS-007", 1.0, "BUS-008", 1.0, "USG-014", 0.0, "USG-015", 1.0).entrySet()) {
            var query = catalog.governQuery(expected.getKey(), null, to.minusSeconds(300), to, "5m", Map.of())
                    .withSystemKey(system).withGrantedSystemKeys(List.of(system));
            var result = BusinessEventFunnelQuery.evaluate(query, events.findAll(), to, Duration.ofMinutes(10));
            assertThat(result.points()).last().extracting(MetricPoint::value).isEqualTo(expected.getValue());
        }
    }

    private static BusinessEventIngestRequest pageVisit(Map.Entry<String, String> owner,
            String id, String user, String page) {
        var event = new BusinessEventIngestRequest();
        event.setSystemKey(owner.getKey());
        event.setProducer(owner.getValue());
        event.setEventId(id);
        event.setUserId(user);
        event.setSessionId("same-session");
        event.setEventType("mbank_page_view");
        event.setSource("demo-page-visit");
        event.setChannel("app");
        event.setPage(page);
        return event;
    }

    private static BusinessEvent clientTiming(String eventId, long durationMs) {
        BusinessEvent event = new BusinessEvent();
        event.setSystemKey("mbank-demo");
        event.setEventId(eventId);
        event.setEventType("mbank_turn_client_timing");
        event.setAgent("bankAssistant");
        event.setChannel("app");
        event.setCreatedAt(OBSERVED_AT);
        event.setDurationMs(durationMs);
        event.setResult("completed");
        event.setEndpoint("/api/bank/chat");
        event.setAppVersion("0.1.0");
        return event;
    }
}
