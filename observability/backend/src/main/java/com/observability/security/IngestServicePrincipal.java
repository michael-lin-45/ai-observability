package com.observability.security;

import java.util.Set;

/** Marker principal for the non-human telemetry ingestion security domain. */
public record IngestServicePrincipal(String name, Set<String> allowedSystems, String writer) {
    public IngestServicePrincipal(String name, Set<String> allowedSystems) {
        this(name, allowedSystems, null);
    }
    public boolean allowsWriter(String producer) {
        return writer == null || writer.equals(producer);
    }

    public static final String ALL_SYSTEMS = "*";

    public IngestServicePrincipal(String name) {
        this(name, Set.of());
    }

    public IngestServicePrincipal {
        allowedSystems = allowedSystems == null ? Set.of() : Set.copyOf(allowedSystems);
        if (allowedSystems.contains(ALL_SYSTEMS) && allowedSystems.size() != 1) {
            throw new IllegalArgumentException("ALL ingest scope cannot be mixed with a restricted list");
        }
    }

    public boolean allowsAllSystems() { return allowedSystems.equals(Set.of(ALL_SYSTEMS)); }

    public boolean allowsSystem(String systemKey) {
        return systemKey != null && !systemKey.isBlank()
                && (allowsAllSystems() || allowedSystems.contains(systemKey));
    }
}
