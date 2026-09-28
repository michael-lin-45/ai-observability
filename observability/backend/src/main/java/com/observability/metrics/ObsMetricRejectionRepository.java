package com.observability.metrics;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ObsMetricRejectionRepository extends JpaRepository<ObsMetricRejection, Long> {

    Optional<ObsMetricRejection> findBySystemKeyAndSourceMetricNameAndReason(
            String systemKey, String sourceMetricName, String reason);

    List<ObsMetricRejection> findBySystemKeyAndLastSeenAtGreaterThanEqualOrderByCountValueDesc(
            String systemKey, Instant since);

    List<ObsMetricRejection> findByLastSeenAtGreaterThanEqualOrderByCountValueDesc(Instant since);

    @Query("select coalesce(sum(r.countValue), 0) from ObsMetricRejection r "
            + "where r.reason in ('CLOCK_SKEW_NEGATIVE_DURATION', 'CLOCK_SKEW_OUT_OF_ORDER')")
    long sumClockSkewCounts();
}
