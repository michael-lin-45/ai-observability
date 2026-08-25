package com.observability.metrics;

import java.util.Locale;

/** OTLP aggregation temporality normalized independently of its numeric or symbolic JSON form. */
public enum MetricAggregationTemporality {
    DELTA,
    CUMULATIVE,
    GAUGE;

    public static MetricAggregationTemporality fromOtlp(String value, MetricInstrument instrument) {
        if (instrument == MetricInstrument.GAUGE) {
            return GAUGE;
        }
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("OTLP aggregation temporality is required");
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if ("1".equals(normalized) || normalized.endsWith("_DELTA") || "DELTA".equals(normalized)) {
            return DELTA;
        }
        if ("2".equals(normalized) || normalized.endsWith("_CUMULATIVE") || "CUMULATIVE".equals(normalized)) {
            return CUMULATIVE;
        }
        throw new IllegalArgumentException("Unsupported OTLP aggregation temporality");
    }
}
