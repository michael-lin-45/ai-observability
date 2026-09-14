package com.observability.metrics;

import com.observability.repository.BusinessEventRepository;
import com.observability.model.BusinessEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Component("businessEventFunnelQueryAdapter")
public class BusinessEventFunnelQueryAdapter implements MetricQueryPort {

    /**
     * One catalog batch asks the same 40-day event window for every business
     * funnel metric. Keep a short, window-keyed snapshot so those concurrent
     * metric evaluations do not each issue an identical H2 full-window query.
     * This is a read-through acceleration only; the metric fact remains the
     * authoritative source and the five-second TTL bounds freshness impact.
     */
    private static final Duration SNAPSHOT_TTL = Duration.ofSeconds(5);
    private final Object snapshotLock = new Object();
    private volatile EventSnapshot snapshot;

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
                loadSnapshot(lookbackStart, query.to()),
                clock.instant(),
                catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
    }

    private List<BusinessEvent> loadSnapshot(Instant from, Instant to) {
        // The frontend aligns governed windows to five-minute boundaries. Keep
        // the exact range in the in-process key as a correctness guard for
        // direct callers that may use an unaligned window.
        SnapshotKey key = new SnapshotKey(from, to);
        EventSnapshot current = snapshot;
        long now = clock.millis();
        if (current != null && current.key().equals(key)
                && now - current.loadedAtMillis() < SNAPSHOT_TTL.toMillis()) {
            return current.events();
        }
        synchronized (snapshotLock) {
            current = snapshot;
            now = clock.millis();
            if (current != null && current.key().equals(key)
                    && now - current.loadedAtMillis() < SNAPSHOT_TTL.toMillis()) {
                return current.events();
            }
            List<BusinessEvent> events = repository
                    .findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(from, to);
            List<BusinessEvent> immutable = events == null ? List.of() : List.copyOf(events);
            snapshot = new EventSnapshot(key, now, immutable);
            return immutable;
        }
    }

    private record SnapshotKey(Instant from, Instant to) {
        private SnapshotKey {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    private record EventSnapshot(SnapshotKey key, long loadedAtMillis, List<BusinessEvent> events) {
    }
}
