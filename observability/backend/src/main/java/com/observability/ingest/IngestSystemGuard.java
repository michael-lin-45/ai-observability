package com.observability.ingest;

import com.observability.security.IngestServicePrincipal;

/** ALL accepts registered systems; an explicitly empty/restricted principal stays narrow. */
public final class IngestSystemGuard {

    private IngestSystemGuard() {
    }

    public static void requireAllowed(IngestServicePrincipal principal,
                                      String systemKey,
                                      SystemDirectory directory) {
        if (principal == null || !principal.allowsSystem(systemKey)) {
            throw new GraphIngestRejected(403, "INGEST_SYSTEM_DENIED");
        }
        boolean registered = directory != null && directory.systems().stream()
                .anyMatch(system -> systemKey.equals(system.systemKey()));
        if (!registered) {
            throw new GraphIngestRejected(400, "SYSTEM_NOT_REGISTERED");
        }
    }
}
