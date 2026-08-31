package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.BusinessEvent;
import com.observability.repository.MetricFactRepository;
import com.observability.service.BusinessEventMetricProjector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class BusinessEventMetricQueryIntegrationTest {

    private static final Instant OBSERVED_AT = Instant.parse("2026-08-31T01:00:00Z");

    @Autowired
    private MetricFactRepository repository;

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

        MetricQuery query = catalog.governQuery(
                "RUN-001",
                null,
                OBSERVED_AT.minusSeconds(300),
                OBSERVED_AT.plusSeconds(60),
                "5m",
                Map.of());
        MetricQueryResult result = adapter.query(query);

        assertThat(repository.count()).isEqualTo(1L);
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("sql");
        assertThat(result.points()).singleElement().satisfies(point -> {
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

        MetricQueryResult result = adapter.query(catalog.governQuery(
                "RUN-001",
                null,
                OBSERVED_AT.minusSeconds(300),
                OBSERVED_AT.plusSeconds(60),
                "5m",
                Map.of()));

        assertThat(repository.count()).isEqualTo(2L);
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(2.0);
            assertThat(point.sum()).isEqualTo(642.0);
        });
    }

    private static BusinessEvent clientTiming(String eventId, long durationMs) {
        BusinessEvent event = new BusinessEvent();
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
