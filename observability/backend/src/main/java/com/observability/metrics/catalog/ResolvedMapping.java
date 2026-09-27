package com.observability.metrics.catalog;

import java.util.Map;

/** One profile rule after it has been applied to a metric name. */
public record ResolvedMapping(
        String metricId,
        String renameCanonicalTo,
        Map<String, String> fixedTags) {

    public ResolvedMapping {
        fixedTags = fixedTags == null ? Map.of() : Map.copyOf(fixedTags);
    }

    public static ResolvedMapping unmapped() {
        return new ResolvedMapping(null, null, Map.of());
    }

    public boolean mapped() {
        return metricId != null && !metricId.isBlank();
    }
}
