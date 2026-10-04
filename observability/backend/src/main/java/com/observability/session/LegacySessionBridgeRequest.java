package com.observability.session;

/**
 * Typed body of the controlled legacy bridge entry (design §N.10.2): the caller must carry the
 * claimed system plus a canonical {@link SessionEventIngestRequest}. The old flat map shape has
 * no identity/idempotency material and is refused, never silently defaulted.
 */
public record LegacySessionBridgeRequest(String systemKey, SessionEventIngestRequest event) {
}
