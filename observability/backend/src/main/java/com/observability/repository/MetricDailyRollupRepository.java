package com.observability.repository;

import com.observability.model.MetricDailyRollup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface MetricDailyRollupRepository extends JpaRepository<MetricDailyRollup, Long> {

    /**
     * Governed daily rollup read. The authorized system range is mandatory in the predicate
     * so unauthorized systems' pre-aggregated rows never enter the query path (R-41, I-14).
     */
    List<MetricDailyRollup> findByMetricIdAndSystemKeyInAndDayEndBetweenOrderByDayEndAsc(
            String metricId, Collection<String> systemKeys, Instant from, Instant to);

    Optional<MetricDailyRollup> findByRollupKey(String rollupKey);
}
