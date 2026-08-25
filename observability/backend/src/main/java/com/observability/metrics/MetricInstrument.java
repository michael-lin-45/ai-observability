package com.observability.metrics;

/** Instrument shape needed to materialize SQL windows with Prometheus-equivalent semantics. */
public enum MetricInstrument {
    COUNTER,
    GAUGE,
    TIMER,
    DISTRIBUTION_SUMMARY,
    DERIVED
}
