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

    /**
     * Ledger read restricted to the server-resolved system range. Callers must pass a non-empty
     * range; an empty range is refused upstream and must never be turned into "every system"
     * (ruling R-41, invariant I-14).
     */
    List<ObsMetricRejection> findBySystemKeyInAndLastSeenAtGreaterThanEqualOrderByCountValueDesc(
            java.util.Collection<String> systemKeys, Instant since);

    @Query("select coalesce(sum(r.countValue), 0) from ObsMetricRejection r "
            + "where r.reason in ('CLOCK_SKEW_NEGATIVE_DURATION', 'CLOCK_SKEW_OUT_OF_ORDER')")
    long sumClockSkewCounts();

    @Query("select coalesce(sum(r.countValue),0) from ObsMetricRejection r where r.systemKey in :systems "
            + "and r.reason in ('CLOCK_SKEW_NEGATIVE_DURATION','CLOCK_SKEW_OUT_OF_ORDER')")
    long sumClockSkewCountsScoped(@org.springframework.data.repository.query.Param("systems") java.util.Collection<String> systems);
}
