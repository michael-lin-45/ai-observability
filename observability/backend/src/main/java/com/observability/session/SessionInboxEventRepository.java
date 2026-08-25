package com.observability.session;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionInboxEventRepository extends JpaRepository<SessionInboxEvent, Long> {

    boolean existsByProducerAndEventId(String producer, String eventId);
}
