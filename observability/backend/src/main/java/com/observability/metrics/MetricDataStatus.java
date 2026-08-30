package com.observability.metrics;

/** Explicit source state; an absent or stale value must never look like a real zero. */
public enum MetricDataStatus {
    FRESH,
    NO_DATA,
    STALE,
    WAITING_SOURCE,
    WAITING_EVALUATION,
    WAITING_EXTERNAL,
    NOT_IMPLEMENTED,
    UNAVAILABLE
}
