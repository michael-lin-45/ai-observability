package com.observability.session;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SessionFactEventRepository extends JpaRepository<SessionFactEvent, Long> {

    Optional<SessionFactEvent> findByProducerAndEventId(String producer, String eventId);

    Optional<SessionFactEvent> findByProducerAndSessionIdAndSequenceNo(
            String producer,
            String sessionId,
            Long sequenceNo);

    List<SessionFactEvent> findBySessionIdOrderBySequenceNoAsc(String sessionId);

    List<SessionFactEvent> findByTraceIdAndSystemKey(String traceId, String systemKey);

    List<SessionFactEvent> findByTraceIdInAndSystemKey(Collection<String> traceIds, String systemKey);

    List<SessionFactEvent> findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
            String systemKey,
            String producer,
            String sessionId);

    @Query("""
            SELECT f.systemKey, f.producer, f.sessionId, f.safeProjectionJson
            FROM SessionFactEvent f WHERE f.systemKey IN :systems
              AND f.occurredAt >= :from AND f.occurredAt < :to AND f.schemaVersion = '1.1'
              AND f.safeProjectionJson LIKE '%"business_result"%'
            ORDER BY f.id
            """)
    List<Object[]> insightReceiptCandidates(@Param("systems") List<String> systems,
            @Param("from") Instant from, @Param("to") Instant to, Pageable limit);
}
