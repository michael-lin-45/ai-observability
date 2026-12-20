package com.observability.service;

import com.observability.dto.BusinessEventIngestRequest;
import com.observability.model.BusinessEvent;
import com.observability.model.AnswerPresented;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.repository.BusinessEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class BusinessEventIdempotencyTest {

    @Autowired
    private BusinessEventRepository repository;

    @Autowired
    private AnswerPresentedRepository answerPresentedRepository;

    @BeforeEach
    void clearRows() {
        repository.deleteAll();
        answerPresentedRepository.deleteAll();
    }

    @Test
    void repeatedNonBlankEventIdIsStoredOnce() {
        BusinessEventService service = new BusinessEventService(
                repository,
                mock(BusinessEventMetricProjector.class));
        BusinessEventIngestRequest request = request("event-1");

        boolean first = service.ingest(request);
        boolean duplicate = service.ingest(request);

        assertThat(first).isTrue();
        assertThat(duplicate).isFalse();
        assertThat(repository.findAll())
                .singleElement()
                .extracting(BusinessEvent::getEventId)
                .isEqualTo("demo:event-1");
    }

    @Test
    void legacyNullEventIdsRemainAccepted() {
        BusinessEventService service = new BusinessEventService(
                repository,
                mock(BusinessEventMetricProjector.class));
        BusinessEventIngestRequest request = request(null);

        assertThat(service.ingest(request)).isTrue();
        assertThat(service.ingest(request)).isTrue();

        assertThat(repository.count()).isEqualTo(2L);
    }

    @Test
    void answerPresentationIsMaterializedWithHashedUserAndClientIdentity() {
        BusinessEventService service = new BusinessEventService(
                repository,
                mock(BusinessEventMetricProjector.class),
                answerPresentedRepository);
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setSystemKey("demo");
        request.setProducer("test");
        request.setEventId("presentation-1");
        request.setEventType("mbank_answer_presented");
        request.setSessionId("session-1");
        request.setTurnId("turn-1");
        request.setAnswerId("turn-1");
        request.setUserId("user-1");
        request.setAnswerStatus("COMPLETED");
        request.setPresentationVersion(1);
        request.setTs("2026-09-04T10:00:00Z");

        assertThat(service.ingest(request)).isTrue();
        assertThat(answerPresentedRepository.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getEventId()).isEqualTo("demo:presentation-1");
            assertThat(row.getTurnId()).isEqualTo("turn-1");
            assertThat(row.getAnswerId()).isEqualTo("turn-1");
            assertThat(row.getUserIdHash()).hasSize(64).doesNotContain("user-1");
            assertThat(row.getAnswerStatus()).isEqualTo("COMPLETED");
        });
    }

    private static BusinessEventIngestRequest request(String eventId) {
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setSystemKey("demo");
        request.setProducer("test");
        request.setEventId(eventId);
        request.setEventType("mbank_page_view");
        request.setPage("chat");
        request.setChannel("app");
        return request;
    }
}
