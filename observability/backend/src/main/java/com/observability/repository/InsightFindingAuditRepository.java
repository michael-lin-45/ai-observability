package com.observability.repository;

import com.observability.model.InsightFindingAudit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface InsightFindingAuditRepository extends JpaRepository<InsightFindingAudit, Long> {

    Optional<InsightFindingAudit> findByEventId(String eventId);

    List<InsightFindingAudit> findByFindingIdOrderByOccurredAtAsc(String findingId);

    List<InsightFindingAudit> findTop50ByOrderByOccurredAtDesc();
}
