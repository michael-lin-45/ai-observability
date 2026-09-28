package com.observability.studio;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record StudioProjectedSpan(String traceId, String spanId, String parentSpanId,
                                  String operationName, String semanticSpanKind,
                                  Instant startTime, Instant endTime, Long durationMillis,
                                  String statusCode, String safeInput, String safeOutput,
                                  Map<String, Object> safeAttributes) {
    public StudioProjectedSpan {
        safeAttributes = Collections.unmodifiableMap(new LinkedHashMap<>(safeAttributes));
    }
}
