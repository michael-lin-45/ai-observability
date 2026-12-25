package com.observability.metrics;

import java.time.Instant;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/** One governed metric point in catalog units (durations are milliseconds). */
public record MetricPoint(
        Instant timestamp,
        Double value,
        Double count,
        Double sum,
        Double p50,
        Double p95,
        Double p99,
        Map<String, String> tags,
        @JsonInclude(JsonInclude.Include.NON_NULL) String systemKey,
        @JsonInclude(JsonInclude.Include.NON_NULL) String sourceContract) {

    public MetricPoint(
            Instant timestamp,
            Double value,
            Double count,
            Double sum,
            Double p50,
            Double p95,
            Double p99,
            Map<String, String> tags) {
        this(timestamp, value, count, sum, p50, p95, p99, tags, null, null);
    }

    public MetricPoint(
            Instant timestamp,
            Double value,
            Double count,
            Double sum,
            Double p50,
            Double p95,
            Double p99,
            Map<String, String> tags,
            String systemKey) {
        this(timestamp, value, count, sum, p50, p95, p99, tags, systemKey, null);
    }

    public MetricPoint {
        tags = tags == null ? Map.of() : Map.copyOf(tags);
        if (sourceContract != null && sourceContract.isBlank()) {
            sourceContract = null;
        }
    }

    public MetricPoint withSourceContract(String contract) {
        return new MetricPoint(timestamp, value, count, sum, p50, p95, p99, tags, systemKey, contract);
    }

    /**
     * Authoritative backend source contract for cross-system compatibility checks (C14).
     * Never trusts user-supplied or telemetry-forged synonym tags.
     */
    public String resolvedSourceContract() {
        if (sourceContract != null && !sourceContract.isBlank()) {
            return sourceContract;
        }
        String internal = tags.get("_source_contract");
        return (internal != null && !internal.isBlank()) ? internal : null;
    }

    /** Wire-contract alias; preserve the existing camel-case field for older consumers. */
    @com.fasterxml.jackson.annotation.JsonProperty(value = "system_key", access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String getSystemKeyWire() { return systemKey; }

    /**
     * True when this window contains a real observation rather than an idle timer
     * heartbeat ({@code count=0}, {@code value=null}). A finite {@code value} of 0
     * (idle counters/gauges) still counts as an observation.
     */
    public boolean hasObservation() {
        if (isFiniteNumber(value) || isFiniteNumber(p50) || isFiniteNumber(p95) || isFiniteNumber(p99)) {
            return true;
        }
        return (count != null && count != 0.0 && Double.isFinite(count))
                || (sum != null && sum != 0.0 && Double.isFinite(sum));
    }

    static Instant lastObservationAt(java.util.List<MetricPoint> points) {
        return points.stream()
                .filter(MetricPoint::hasObservation)
                .map(MetricPoint::timestamp)
                .max(Instant::compareTo)
                .orElse(null);
    }

    private static boolean isFiniteNumber(Double sample) {
        return sample != null && Double.isFinite(sample);
    }
}
