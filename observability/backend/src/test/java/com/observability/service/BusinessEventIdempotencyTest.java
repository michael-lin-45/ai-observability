package com.observability.service;

import com.observability.dto.BusinessEventIngestRequest;
import com.observability.model.BusinessEvent;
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

    @BeforeEach
    void clearRows() {
        repository.deleteAll();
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
                .isEqualTo("event-1");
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

    private static BusinessEventIngestRequest request(String eventId) {
        BusinessEventIngestRequest request = new BusinessEventIngestRequest();
        request.setEventId(eventId);
        request.setEventType("mbank_page_view");
        request.setPage("chat");
        request.setChannel("app");
        return request;
    }
}
