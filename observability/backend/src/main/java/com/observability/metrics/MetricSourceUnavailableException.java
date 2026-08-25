package com.observability.metrics;

/** Sanitized source failure that never exposes an upstream response body. */
public class MetricSourceUnavailableException extends RuntimeException {
    public MetricSourceUnavailableException(String message) {
        super(message);
    }

    public MetricSourceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
