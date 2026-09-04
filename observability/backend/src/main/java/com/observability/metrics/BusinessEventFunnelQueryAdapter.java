package com.observability.metrics;

import com.observability.repository.BusinessEventRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Component("businessEventFunnelQueryAdapter")
public class BusinessEventFunnelQueryAdapter implements MetricQueryPort {

    private final BusinessEventRepository repository;
    private final BackendMetricCatalog catalog;
    private final Clock clock;
    private final Duration freshnessThreshold;

    @Autowired
    public BusinessEventFunnelQueryAdapter(
            BusinessEventRepository repository,
            BackendMetricCatalog catalog,
            @Value("${observability.metrics.freshness-threshold:PT10M}") Duration freshnessThreshold) {
        this(repository, catalog, Clock.systemUTC(), freshnessThreshold);
    }

    BusinessEventFunnelQueryAdapter(
            BusinessEventRepository repository,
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
        if (query == null || !BusinessEventFunnelQuery.supports(query.metricId())) {
            return MetricQueryResult.noData(query, "business-event");
        }
        MetricDataStatus directoryStatus = catalog.describe(query.metricId()).directoryDataStatus();
        if (directoryStatus != null) {
            return MetricQueryResult.empty(query, directoryStatus, "catalog");
        }
        Instant lookbackStart = query.from().minus(Duration.ofDays(40));
        return BusinessEventFunnelQuery.evaluate(
                query,
                repository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(lookbackStart, query.to()),
                clock.instant(),
                catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
    }
}
