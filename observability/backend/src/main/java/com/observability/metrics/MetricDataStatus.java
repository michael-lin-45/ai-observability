package com.observability.metrics;

/** Explicit source state; an absent or stale value must never look like a real zero. */
public enum MetricDataStatus {
    FRESH,
    STALE,
    WAITING_SOURCE,
    NOT_IMPLEMENTED,
    UNAVAILABLE
}
