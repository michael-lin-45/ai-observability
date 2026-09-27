package com.observability.repository;

import com.observability.model.MetricFact;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface MetricFactRepository extends JpaRepository<MetricFact, Long> {
    boolean existsByFingerprint(String fingerprint);
    boolean existsBySystemKeyAndFingerprint(String systemKey, String fingerprint);
    long countByFingerprint(String fingerprint);
    boolean existsByMetricId(String metricId);

    List<MetricFact> findByMetricIdAndWindowEndBetweenOrderByWindowEndAsc(
            String metricId, Instant from, Instant to);
}
