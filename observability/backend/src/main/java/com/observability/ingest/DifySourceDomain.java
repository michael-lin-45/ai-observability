package com.observability.ingest;

import java.util.UUID;

/** Dify source identifiers supplied by the domain-scoped graph writer. */
public record DifySourceDomain(String tenant, String app, String release) {
    public boolean valid() {
        return canonical(tenant) && canonical(app) && canonical(release);
    }

    private static boolean canonical(String value) {
        return value != null && value.length() == 36 && value.matches(
                "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
                && !value.equals(new UUID(0, 0).toString());
    }
}
