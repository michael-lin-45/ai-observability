package com.observability.insight;

import com.observability.metrics.MetricDataStatus;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Auditable evidence envelope attached to every metric-backed insight. */
public record InsightEvidence(
        List<String> metricIds,
        long sampleSize,
        Instant windowStart,
        Instant windowEnd,
        MetricDataStatus sourceStatus,
        String source,
        Instant sourceUpdatedAt,
        Map<String, String> traceQuery,
        Map<String, String> sessionQuery) {

    public InsightEvidence {
        metricIds = metricIds == null ? List.of() : List.copyOf(metricIds);
        Objects.requireNonNull(windowStart, "windowStart");
        Objects.requireNonNull(windowEnd, "windowEnd");
        Objects.requireNonNull(sourceStatus, "sourceStatus");
        source = source == null || source.isBlank() ? "unknown" : source;
        traceQuery = traceQuery == null ? Map.of() : Map.copyOf(traceQuery);
        sessionQuery = sessionQuery == null ? Map.of() : Map.copyOf(sessionQuery);
        if (sampleSize < 0 || windowStart.isAfter(windowEnd)) {
            throw new IllegalArgumentException("invalid insight evidence");
        }
    }

    public Map<String, Object> toMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("metricIds", metricIds);
        result.put("sampleSize", sampleSize);
        result.put("windowStart", windowStart.toString());
        result.put("windowEnd", windowEnd.toString());
        result.put("sourceStatus", sourceStatus.name());
        result.put("source", source);
        result.put("sourceUpdatedAt", sourceUpdatedAt == null ? null : sourceUpdatedAt.toString());
        result.put("traceQuery", traceQuery);
        result.put("sessionQuery", sessionQuery);
        return result;
    }
}
