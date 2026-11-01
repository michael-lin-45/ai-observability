package com.observability.session;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionFactEventRepository extends JpaRepository<SessionFactEvent, Long> {

    Optional<SessionFactEvent> findByProducerAndEventId(String producer, String eventId);

    Optional<SessionFactEvent> findByProducerAndSessionIdAndSequenceNo(
            String producer,
            String sessionId,
            Long sequenceNo);

    List<SessionFactEvent> findBySessionIdOrderBySequenceNoAsc(String sessionId);

    List<SessionFactEvent> findByTraceIdAndSystemKey(String traceId, String systemKey);

    List<SessionFactEvent> findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
            String systemKey,
            String producer,
            String sessionId);
}
