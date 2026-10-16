package com.observability.insight;

import java.util.List;
import java.util.concurrent.CompletionStage;

/** Optional provider boundary. Implementations must return without blocking and honour cancellation. */
public interface InsightExplanationPort {
    record Request(String schemaVersion, String metricId, String statistic, double value,
                   long sampleSize, String severity, String from, String to, List<String> evidenceRefs) {
        public Request { evidenceRefs = List.copyOf(evidenceRefs); }
    }
    record Response(String modelId, String json) { }
    CompletionStage<Response> explain(Request request);
}
