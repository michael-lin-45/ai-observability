package com.observability.studio;

import java.util.Map;

/** Source row selected from Studio trace_detail. Content values are masked by the projector. */
public record StudioTraceDetail(String traceId, String spanId, String parentSpanId,
                                String spanType, String spanName, Long startTimeMicros,
                                Long endTimeMicros, String statusCode, String input,
                                String output, Map<String, Object> attributes) { }
