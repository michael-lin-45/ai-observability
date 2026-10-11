package com.observability.security;

import java.util.Set;

/** Marker principal for the non-human telemetry ingestion security domain. */
public record IngestServicePrincipal(String name, Set<String> allowedSystems) {

    public IngestServicePrincipal(String name) {
        this(name, Set.of());
    }

    public IngestServicePrincipal {
        allowedSystems = allowedSystems == null ? Set.of() : Set.copyOf(allowedSystems);
    }
}
