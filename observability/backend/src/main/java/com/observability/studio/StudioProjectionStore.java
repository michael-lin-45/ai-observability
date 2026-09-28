package com.observability.studio;

/**
 * Projection transaction port. projectAndAdvance and skipAndAdvance must atomically persist the
 * projection/disposition and source cursor under (sourceInstance, sourceRowId).
 */
public interface StudioProjectionStore {
    long cursor(String sourceInstance);

    void projectAndAdvance(String sourceInstance, long sourceRowId, StudioTraceProjection projection);

    void skipAndAdvance(String sourceInstance, long sourceRowId);

    void quarantine(String sourceInstance, long sourceRowId, String traceId, String reason);
}
