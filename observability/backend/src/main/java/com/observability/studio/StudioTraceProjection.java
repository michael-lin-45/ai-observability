package com.observability.studio;

import java.util.List;

/** Safe canonical projection used by existing trace/topology writers; Studio stays Phase 2. */
public record StudioTraceProjection(String sourceInstance, long sourceRowId, String traceId,
                                    String sessionId, int mode, String status, Long sourceDurationMillis,
                                    boolean successEligible, boolean failureEligible,
                                    boolean durationMetricEligible,
                                    List<StudioProjectedSpan> spans,
                                    StudioTopologyProjection topology,
                                    String systemKey, String producer) {
    public StudioTraceProjection {
        spans = List.copyOf(spans);
    }

    public StudioTraceProjection(String sourceInstance, long sourceRowId, String traceId,
                                 String sessionId, int mode, String status, Long sourceDurationMillis,
                                 boolean successEligible, boolean failureEligible,
                                 boolean durationMetricEligible, List<StudioProjectedSpan> spans,
                                 StudioTopologyProjection topology) {
        this(sourceInstance, sourceRowId, traceId, sessionId, mode, status, sourceDurationMillis,
                successEligible, failureEligible, durationMetricEligible, spans, topology, null, null);
    }
}
