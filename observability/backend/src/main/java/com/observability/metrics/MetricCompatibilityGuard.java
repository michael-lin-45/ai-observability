package com.observability.metrics;

import java.time.Instant;

/**
 * Durable at-most-once gate for non-authoritative compatibility side effects.
 * Authoritative MetricFact ingestion must complete before this gate is claimed.
 */
@FunctionalInterface
public interface MetricCompatibilityGuard {
    boolean claim(String batchFingerprint, Instant claimedAt);
}
