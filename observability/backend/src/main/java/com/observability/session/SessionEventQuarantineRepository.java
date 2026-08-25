package com.observability.session;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionEventQuarantineRepository extends JpaRepository<SessionEventQuarantine, Long> {

    boolean existsByProducerAndEventId(String producer, String eventId);
}
