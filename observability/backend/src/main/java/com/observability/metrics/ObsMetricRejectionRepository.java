package com.observability.metrics;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ObsMetricRejectionRepository extends JpaRepository<ObsMetricRejection, Long> {

    Optional<ObsMetricRejection> findBySystemKeyAndSourceMetricNameAndReason(
            String systemKey, String sourceMetricName, String reason);

    List<ObsMetricRejection> findBySystemKeyAndLastSeenAtGreaterThanEqualOrderByCountValueDesc(
            String systemKey, Instant since);

    List<ObsMetricRejection> findByLastSeenAtGreaterThanEqualOrderByCountValueDesc(Instant since);
}
