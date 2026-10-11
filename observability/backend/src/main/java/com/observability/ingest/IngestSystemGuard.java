package com.observability.ingest;

import com.observability.security.IngestServicePrincipal;

/** Empty allow-list fails closed. The system key must also be a registered row. */
public final class IngestSystemGuard {

    private IngestSystemGuard() {
    }

    public static void requireAllowed(IngestServicePrincipal principal,
                                      String systemKey,
                                      SystemDirectory directory) {
        if (principal == null || principal.allowedSystems() == null || principal.allowedSystems().isEmpty()
                || systemKey == null || systemKey.isBlank()
                || !principal.allowedSystems().contains(systemKey)) {
            throw new GraphIngestRejected(403, "INGEST_SYSTEM_DENIED");
        }
        boolean registered = directory != null && directory.systems().stream()
                .anyMatch(system -> systemKey.equals(system.systemKey()));
        if (!registered) {
            throw new GraphIngestRejected(400, "SYSTEM_NOT_REGISTERED");
        }
    }
}
