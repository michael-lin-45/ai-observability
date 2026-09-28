package com.observability.studio;

public record StudioTopologyNode(String spanId, String parentSpanId, String semanticSpanKind,
                                 String componentType, String source, String loopId, Integer loopIndex) { }
