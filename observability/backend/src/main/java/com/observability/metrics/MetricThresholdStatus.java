package com.observability.metrics;

/** Threshold interpretation is independent from source availability and freshness. */
public enum MetricThresholdStatus {
    OK,
    WARN,
    RISK,
    UNKNOWN
}
