package com.observability.studio;

/**
 * Source row selected from Studio trace_summary. A source adapter may set sessionId only from
 * the versioned source profile's explicit conversation/session identity (currently
 * trace_summary.inputs.conversation_id); it must not infer it from business_id or trace_id.
 */
public record StudioTraceSummary(long sourceRowId, String traceId, String sessionId, int mode,
                                 String status, Long durationMillis, String producer, String spaceId) {
    public StudioTraceSummary(long sourceRowId, String traceId, String sessionId, int mode,
                              String status, Long durationMillis) {
        this(sourceRowId, traceId, sessionId, mode, status, durationMillis, null, null);
    }

    public StudioTraceSummary(long sourceRowId, String traceId, int mode,
                              String status, Long durationMillis) {
        this(sourceRowId, traceId, null, mode, status, durationMillis, null, null);
    }
}
