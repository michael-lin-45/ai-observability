package com.observability.studio;

import java.util.List;

/** Parent references are preserved as-is; no sequential edges are inferred for loops. */
public record StudioTopologyProjection(List<StudioTopologyNode> nodes, List<StudioTopologyEdge> edges) {
    public StudioTopologyProjection {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }
}
