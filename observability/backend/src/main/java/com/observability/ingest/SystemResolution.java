package com.observability.ingest;

/** Result of the system-identity chain. {@code UNKNOWN} is explicit, never a guess of a real system. */
public record SystemResolution(String systemKey, String reasonCode) {

    public static final String UNKNOWN = "UNKNOWN";
    public static final String MATCHED = "MATCHED";
    public static final String UNREGISTERED = "UNREGISTERED";
    public static final String UNKNOWN_ENV = "UNKNOWN_ENV";
    public static final String CONFLICTING_IDENTITY = "CONFLICTING_SYSTEM_IDENTITY";

    public SystemResolution {
        if (systemKey == null || systemKey.isBlank()) {
            throw new IllegalArgumentException("systemKey is required");
        }
        if (reasonCode == null || reasonCode.isBlank()) {
            throw new IllegalArgumentException("reasonCode is required");
        }
    }

    public boolean matched() {
        return MATCHED.equals(reasonCode);
    }

    public static SystemResolution matched(String systemKey) {
        return new SystemResolution(systemKey, MATCHED);
    }

    public static SystemResolution unregistered() {
        return new SystemResolution(UNKNOWN, UNREGISTERED);
    }
}
