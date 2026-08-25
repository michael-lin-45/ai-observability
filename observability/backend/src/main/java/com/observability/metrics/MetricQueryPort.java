package com.observability.metrics;

/** Replaceable hot/authoritative metric query boundary. */
@FunctionalInterface
public interface MetricQueryPort {
    MetricQueryResult query(MetricQuery query);
}
