package com.observability.session;

import org.springframework.http.HttpStatus;

/**
 * Pre-check refusal of the legacy bridge entry (§N.10.2): flat body without identity material
 * (400 LEGACY_BRIDGE_IDENTITY_REQUIRED), unregistered producer (400), or a producer whose
 * registered system disagrees with the claimed one (409 SYSTEM_ATTRIBUTION_CONFLICT).
 */
public class LegacySessionBridgeException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public LegacySessionBridgeException(HttpStatus status, String code, String reason) {
        super(reason);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
