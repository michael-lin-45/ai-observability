package com.observability.security;

import com.observability.ingest.GraphIngestRejected;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Explicit opt-in. Graph ownership never follows from a shared token or a request field. */
@Component
public final class GraphWriterBindings {
    private final Map<String, String> owners;

    public GraphWriterBindings(@Value("${obs.graph.writer-bindings:}") String bindings) {
        var result = new HashMap<String, String>();
        if (!bindings.isEmpty()) {
            for (String pair : bindings.split(",", -1)) {
                var parts = pair.split(":", -1);
                if (parts.length != 2 || !parts[0].matches("[A-Za-z0-9_.-]{1,64}")
                        || !parts[1].matches("[A-Za-z0-9_.-]{1,128}")
                        || result.putIfAbsent(parts[0], parts[1]) != null) {
                    throw new IllegalStateException("INVALID_GRAPH_WRITER_BINDING");
                }
            }
        }
        owners = Map.copyOf(result);
    }

    void requireDifyOwner(String system) {
        if (!system.isEmpty() && !"df-agent".equals(owners.get(system))) {
            throw new IllegalStateException("DIFY_GRAPH_WRITER_NOT_REGISTERED");
        }
    }

    void validate(Collection<IngestServicePrincipal> writers) {
        owners.forEach((system, owner) -> {
            if (writers.stream().noneMatch(p -> p.allowsSystem(system) && owner.equals(p.writer()))) {
                throw new IllegalStateException("GRAPH_WRITER_NOT_REGISTERED");
            }
        });
    }

    public void require(IngestServicePrincipal principal, String system, boolean namedOnly) {
        if (principal == null || !principal.allowsSystem(system)) {
            throw new GraphIngestRejected(403, "INGEST_SYSTEM_DENIED");
        }
        String owner = owners.get(system);
        if (owner == null ? namedOnly || principal.writer() != null : !owner.equals(principal.writer())) {
            throw new GraphIngestRejected(403, "GRAPH_WRITER_DENIED");
        }
    }
}
