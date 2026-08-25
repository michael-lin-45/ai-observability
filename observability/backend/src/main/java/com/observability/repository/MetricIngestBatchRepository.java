package com.observability.repository;

import com.observability.model.MetricIngestBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface MetricIngestBatchRepository extends JpaRepository<MetricIngestBatch, Long> {
    boolean existsByFingerprint(String fingerprint);
    long countByFingerprint(String fingerprint);
}
