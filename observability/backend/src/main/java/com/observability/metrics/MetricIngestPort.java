package com.observability.metrics;

/** Durable metric-fact write port; implementations must be idempotent by fingerprint. */
@FunctionalInterface
public interface MetricIngestPort {
    MetricIngestResult ingest(MetricObservation observation);
}
