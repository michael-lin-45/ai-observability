package com.observability.studio;

public record StudioTopologyEdge(String parentSpanId, String childSpanId) { }
