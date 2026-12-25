package com.observability.security;

/**
 * Thrown when client-supplied system scope parameters are malformed, conflicting, or exceed bounds.
 * Mapped to HTTP 400 so invalid inputs never silently widen or fall back to "all systems" (Topic 87 §4.1, B06).
 */
public class ScopeRequestException extends RuntimeException {

    private final String code;

    public ScopeRequestException(String code, String message) {
        super(message);
        this.code = code == null || code.isBlank() ? "INVALID_SYSTEM_SCOPE_REQUEST" : code;
    }

    public String getCode() {
        return code;
    }
}
