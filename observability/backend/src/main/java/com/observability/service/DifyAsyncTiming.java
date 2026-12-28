package com.observability.service;

import com.observability.model.SpanEntity;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Scope the asynchronous timing exception to an exact Dify queue delivery. */
final class DifyAsyncTiming {
    private DifyAsyncTiming() {}

    static boolean isDelivery(SpanEntity child, SpanEntity parent) {
        return "PRODUCER".equals(parent.getKind()) && "CONSUMER".equals(child.getKind())
                && parent.getDifyNativeRegistration() != null
                && parent.getDifyNativeRegistration().equals(child.getDifyNativeRegistration())
                && Objects.equals(parent.getTraceId(), child.getTraceId())
                && Objects.equals(parent.getSystemKey(), child.getSystemKey())
                && parent.getSpanId() != null && parent.getSpanId().equals(child.getParentSpanId());
    }

    // Older ingesters flagged both endpoints as out-of-order. Only disregard the
    // flag on a verified workflow's exact pair, with no other flagged endpoint.
    static Set<String> legacyDelivery(List<SpanEntity> spans, String owner) {
        var flagged = spans.stream().filter(s -> s.getClockSkewReason() != null
                && !s.getClockSkewReason().isBlank()).limit(3).toList();
        if (flagged.size() != 2 || flagged.stream().anyMatch(s ->
                !"CLOCK_SKEW_OUT_OF_ORDER".equals(s.getClockSkewReason()))) return Set.of();
        var producer = "PRODUCER".equals(flagged.get(0).getKind()) ? flagged.get(0) : flagged.get(1);
        var consumer = flagged.get(0) == producer ? flagged.get(1) : flagged.get(0);
        if (!isDelivery(consumer, producer) || producer.getStartTime() == null || consumer.getStartTime() == null
                || producer.getEndTime() == null || consumer.getEndTime() == null
                || consumer.getStartTime().isBefore(producer.getStartTime())
                || !consumer.getEndTime().isAfter(producer.getEndTime())
                || spans.stream().noneMatch(s -> owner.equals(s.getSpanId())
                        && consumer.getSpanId().equals(s.getParentSpanId()))) return Set.of();
        return Set.of(producer.getSpanId(), consumer.getSpanId());
    }
}
