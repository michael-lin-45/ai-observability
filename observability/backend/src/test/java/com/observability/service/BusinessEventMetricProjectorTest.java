package com.observability.service;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.MetricObservation;
import com.observability.model.BusinessEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class BusinessEventMetricProjectorTest {

    @Test
    void pageViewAndQuestionAndSuggestionClickBecomeGovernedCounters() {
        assertCounter("mbank_page_view", "USG-002", "ai.agent.access.page.count");
        assertCounter("mbank_question_submit", "USG-003", "ai.agent.question.total.count");
        assertCounter("mbank_suggestion_click", "BUS-007", "ai.agent.suggestion.prompt.click.count");
    }

    @Test
    void textClientTerminalTimingBecomesRun001AndRun025HistogramFacts() {
        MetricIngestPort ingestPort = mock(MetricIngestPort.class);
        BusinessEventMetricProjector projector = new BusinessEventMetricProjector(
                ingestPort,
                new BackendMetricCatalog());
        BusinessEvent event = event("mbank_turn_client_timing");
        event.setDurationMs(321L);
        event.setResult("completed");
        event.setEndpoint("/api/bank/chat");
        event.setAppVersion("0.1.0");

        projector.project(event);

        ArgumentCaptor<MetricObservation> captured = ArgumentCaptor.forClass(MetricObservation.class);
        verify(ingestPort, times(2)).ingest(captured.capture());
        assertThat(captured.getAllValues()).extracting(MetricObservation::metricId)
                .containsExactly("RUN-001", "RUN-025");
        assertThat(captured.getAllValues()).allSatisfy(observation -> {
            assertThat(observation.instrument()).isEqualTo(MetricInstrument.TIMER);
            assertThat(observation.count()).isEqualTo(1.0);
            assertThat(observation.sum()).isEqualTo(321.0);
            assertThat(observation.bucketCounts())
                    .hasSize(14)
                    .hasSize(observation.explicitBounds().size() + 1);
        });
        assertThat(captured.getAllValues().get(0).canonicalName())
                .isEqualTo("ai.agent.turn.client.duration");
        assertThat(captured.getAllValues().get(0).tags())
                .containsEntry("result", "completed")
                .containsEntry("modality", "text");
        assertThat(captured.getAllValues().get(1).canonicalName())
                .isEqualTo("ai.agent.turn.text.duration");
        assertThat(captured.getAllValues().get(1).tags()).isEmpty();
    }

    @Test
    void distinctCountsAndHumanClickStayOnEventPlaneUntilAuthoritativeMaterialization() {
        MetricIngestPort ingestPort = mock(MetricIngestPort.class);
        BusinessEventMetricProjector projector = new BusinessEventMetricProjector(
                ingestPort,
                new BackendMetricCatalog());

        projector.project(event("mbank_session_start"));
        projector.project(event("mbank_online_heartbeat"));
        projector.project(event("mbank_human_click"));

        verify(ingestPort, never()).ingest(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void legacyCardClickDoesNotMasqueradeAsSuggestionClick() {
        MetricIngestPort ingestPort = mock(MetricIngestPort.class);
        new BusinessEventMetricProjector(ingestPort, new BackendMetricCatalog())
                .project(event("mbank_card_click"));

        verify(ingestPort, never()).ingest(org.mockito.ArgumentMatchers.any());
    }

    private static void assertCounter(String eventType,
                                      String metricId,
                                      String canonicalName) {
        MetricIngestPort ingestPort = mock(MetricIngestPort.class);
        BusinessEventMetricProjector projector = new BusinessEventMetricProjector(
                ingestPort,
                new BackendMetricCatalog());
        BusinessEvent event = event(eventType);
        event.setCardType("wealth");
        event.setSuggestionId("balance");
        event.setPage("chat");

        projector.project(event);

        ArgumentCaptor<MetricObservation> captured = ArgumentCaptor.forClass(MetricObservation.class);
        verify(ingestPort).ingest(captured.capture());
        MetricObservation observation = captured.getValue();
        assertThat(observation.metricId()).isEqualTo(metricId);
        assertThat(observation.canonicalName()).isEqualTo(canonicalName);
        assertThat(observation.instrument()).isEqualTo(MetricInstrument.COUNTER);
        assertThat(observation.value()).isEqualTo(1.0);
    }

    private static BusinessEvent event(String eventType) {
        BusinessEvent event = new BusinessEvent();
        event.setEventId("event-1");
        event.setEventType(eventType);
        event.setAgent("bankAssistant");
        event.setChannel("app");
        event.setCreatedAt(Instant.parse("2026-08-31T01:00:00Z"));
        return event;
    }
}
