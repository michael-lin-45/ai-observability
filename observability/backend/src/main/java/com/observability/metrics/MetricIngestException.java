package com.observability.metrics;

/** Signals OTLP retry semantics when the authoritative fact store cannot accept data. */
public class MetricIngestException extends RuntimeException {
    public MetricIngestException(String message, Throwable cause) {
        super(message, cause);
    }
}
