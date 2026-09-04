package com.observability.metrics;

import com.observability.repository.SessionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

@Component("satisfactionFunnelQueryAdapter")
public class SatisfactionFunnelQueryAdapter implements MetricQueryPort {

    private final SessionRepository repository;
    private final BackendMetricCatalog catalog;
    private final Clock clock;
    private final Duration freshnessThreshold;

    @Autowired
    public SatisfactionFunnelQueryAdapter(
            SessionRepository repository,
            BackendMetricCatalog catalog,
            @Value("${observability.metrics.freshness-threshold:PT10M}") Duration freshnessThreshold) {
        this(repository, catalog, Clock.systemUTC(), freshnessThreshold);
    }

    SatisfactionFunnelQueryAdapter(
            SessionRepository repository,
            BackendMetricCatalog catalog,
            Clock clock,
            Duration freshnessThreshold) {
        this.repository = repository;
        this.catalog = catalog;
        this.clock = clock;
        this.freshnessThreshold = freshnessThreshold;
    }

    @Override
    public MetricQueryResult query(MetricQuery query) {
        if (query == null || !SatisfactionFunnelQuery.supports(query.metricId())) {
            return MetricQueryResult.noData(query, "satisfaction");
        }
        MetricDataStatus directoryStatus = catalog.describe(query.metricId()).directoryDataStatus();
        if (directoryStatus != null) {
            return MetricQueryResult.empty(query, directoryStatus, "catalog");
        }
        Instant lookbackStart = query.from().minus(Duration.ofDays(40));
        return SatisfactionFunnelQuery.evaluate(
                query,
                repository.findAllByLastActivityBetween(lookbackStart, query.to()),
                clock.instant(),
                catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
    }
}
