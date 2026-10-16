package com.observability.session;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionEventQuarantineRepository extends JpaRepository<SessionEventQuarantine, Long> {

    boolean existsByProducerAndEventId(String producer, String eventId);

    java.util.List<SessionEventQuarantine> findBySystemKeyInOrderByReceivedAtDesc(
            java.util.Collection<String> systemKeys, org.springframework.data.domain.Pageable page);
}
