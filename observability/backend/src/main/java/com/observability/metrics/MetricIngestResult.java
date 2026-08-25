package com.observability.metrics;

/** Atomic authoritative-ingest outcome used to suppress retry side effects. */
public enum MetricIngestResult {
    INSERTED,
    DUPLICATE
}
