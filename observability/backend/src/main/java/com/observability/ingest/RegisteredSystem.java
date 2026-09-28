package com.observability.ingest;

import java.util.Set;

/** One row of {@code obs_system} plus the service names that identify it. */
public record RegisteredSystem(
        String systemKey,
        String mappingProfile,
        Set<String> resourceServiceNames,
        String deploymentEnvironment,
        String status,
        String upstreamSystemCode) {

    public RegisteredSystem(
            String systemKey,
            String mappingProfile,
            Set<String> resourceServiceNames,
            String deploymentEnvironment,
            String status) {
        this(systemKey, mappingProfile, resourceServiceNames, deploymentEnvironment, status, null);
    }

    public RegisteredSystem {
        resourceServiceNames = resourceServiceNames == null ? Set.of() : Set.copyOf(resourceServiceNames);
    }
}
