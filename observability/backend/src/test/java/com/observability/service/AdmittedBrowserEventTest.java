package com.observability.service;

import com.observability.dto.BusinessEventIngestRequest;
import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdmittedBrowserEventTest {

    private BusinessEventRepository repository;
    private BusinessEventService service;

    @BeforeEach
    void setUp() {
        repository = mock(BusinessEventRepository.class);
        service = new BusinessEventService(repository, mock(BusinessEventMetricProjector.class));
        when(repository.existsByEventId(any())).thenReturn(false);
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void browserClickOnAnAdmittedVisitIsStoredUnderThatVisit() {
        BusinessEvent visit = new BusinessEvent();
        visit.setEventType("mbank_page_view");
        visit.setSource("demo-page-visit");
        visit.setSystemKey("mbank-demo");
        visit.setProducer("mobile-ai-bank-agent");
        visit.setUserId("user-a");
        visit.setSessionId("session-a");
        when(repository.findByEventTypeAndSourceAndSessionId(
                "mbank_page_view", "demo-page-visit", "session-a")).thenReturn(List.of(visit));

        BusinessEventIngestRequest click = new BusinessEventIngestRequest();
        click.setEventId("click-1");
        click.setEventType("mbank_suggestion_click");
        click.setSessionId("session-a");
        click.setUserId("user-a");
        click.setSuggestionId("prompt-home-0");
        click.setExposureId("exposure-1");
        click.setPage("chat");

        assertThat(service.ingestAdmittedBrowserEvent(click)).isTrue();
        verify(repository).saveAndFlush(any(BusinessEvent.class));
    }

    @Test
    void unknownSessionStaysOutOfTheMetricFact() {
        when(repository.findByEventTypeAndSourceAndSessionId(any(), any(), any())).thenReturn(List.of());
        BusinessEventIngestRequest click = new BusinessEventIngestRequest();
        click.setEventId("click-2");
        click.setEventType("mbank_suggestion_click");
        click.setSessionId("never-admitted");
        click.setUserId("user-a");

        assertThat(service.ingestAdmittedBrowserEvent(click)).isFalse();
        verify(repository, never()).saveAndFlush(any());
    }
}
