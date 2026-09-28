package com.observability.service;

import com.observability.model.SpanEntity;

import java.util.List;

/** Keeps traces with explicit clock-skew evidence out of latency samples. */
final class ClockSkewMetricEligibility {

    private ClockSkewMetricEligibility() {
    }

    static boolean isEligible(List<SpanEntity> spans) {
        return spans != null
                && !spans.isEmpty()
                && spans.stream().noneMatch(span -> span.getClockSkewReason() != null
                        && !span.getClockSkewReason().isBlank());
    }
}
