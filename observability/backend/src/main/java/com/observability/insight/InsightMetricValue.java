package com.observability.insight;

/** Numeric fact plus its mandatory provenance; value is null when evidence is unavailable. */
public record InsightMetricValue(Double value, InsightEvidence evidence) {
}
