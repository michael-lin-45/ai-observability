package com.observability.service;

import com.observability.model.SpanEntity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ClockSkewMetricEligibilityTest {

    @Test
    void keepsAnomalyFreeTracesEligibleForLatencyFallback() {
        SpanEntity root = span("root", null, null);
        SpanEntity child = span("child", "root", null);

        assertThat(ClockSkewMetricEligibility.isEligible(List.of(root, child))).isTrue();
    }

    @Test
    void excludesTheWholeTraceFromLatencyWhenAnySpanHasClockSkewEvidence() {
        SpanEntity root = span("root", null, null);
        SpanEntity child = span("child", "root", "CLOCK_SKEW_OUT_OF_ORDER");

        assertThat(ClockSkewMetricEligibility.isEligible(List.of(root, child))).isFalse();
    }

    @Test
    void doesNotTreatAnEmptyTraceAsMetricEvidence() {
        assertThat(ClockSkewMetricEligibility.isEligible(List.of())).isFalse();
    }

    private static SpanEntity span(String id, String parentId, String clockSkewReason) {
        SpanEntity span = new SpanEntity();
        span.setSpanId(id);
        span.setParentSpanId(parentId);
        span.setClockSkewReason(clockSkewReason);
        return span;
    }
}
