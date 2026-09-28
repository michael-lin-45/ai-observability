package com.observability.studio;

import java.util.List;

/** Read-only source port; implementations own DB credentials and schema fingerprint calculation. */
public interface StudioTraceSource {
    String schemaFingerprint(String sourceInstance);

    List<StudioTraceSummary> readSummariesAfter(String sourceInstance, long afterId, int limit);

    List<StudioTraceDetail> readDetails(String sourceInstance, String traceId);
}
