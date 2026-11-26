package com.observability.ingest;

/** Shared directory identifiers, bounded by the existing 64-character primary-key columns. */
public final class SystemIdentifiers {
    public static final String SYSTEM_PATTERN = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}";
    public static final String PRODUCER_PATTERN = "[A-Za-z0-9][A-Za-z0-9._:/-]{0,63}";
    private SystemIdentifiers() {}
    public static boolean system(String value) { return value != null && value.matches(SYSTEM_PATTERN); }
    public static boolean producer(String value) { return value != null && value.matches(PRODUCER_PATTERN); }
}
