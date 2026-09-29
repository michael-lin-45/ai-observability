package com.observability.session;

/** One business session, keyed by system, producer and session id together (design §N.1.3). */
public record SessionIdentity(String systemKey, String producer, String sessionId) {

    public static final String UNKNOWN_SYSTEM_KEY = "UNKNOWN";

    public static SessionIdentity of(String systemKey, String producer, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
        String resolvedSystem = systemKey == null || systemKey.isBlank() ? UNKNOWN_SYSTEM_KEY : systemKey.trim();
        return new SessionIdentity(resolvedSystem, producer, sessionId.trim());
    }
}
