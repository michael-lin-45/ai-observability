package com.observability.session;

import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * Controlled compatibility entry for the legacy human bridge POST (§N.10.2). Keeps the human
 * OBS_ADMIN_DIAGNOSTICS + CSRF contract, refuses the old flat write, and only forwards a
 * canonical event through the single reliable ingest → materializer projection.
 *
 * Pre-check chain: identity material (systemKey + canonical event) → 400
 * LEGACY_BRIDGE_IDENTITY_REQUIRED; unregistered producer → 400 PRODUCER_UNREGISTERED;
 * body-claimed system disagrees with the registered attribution → 409
 * SYSTEM_ATTRIBUTION_CONFLICT (the body can never self-grant a system); registered but not
 * granted to the current principal → AccessDeniedException (audited at the controller layer).
 */
@Service
public class LegacySessionBridgeService {

    static final String IDENTITY_REQUIRED = "LEGACY_BRIDGE_IDENTITY_REQUIRED";
    static final String PRODUCER_UNREGISTERED = "PRODUCER_UNREGISTERED";
    static final String SYSTEM_ATTRIBUTION_CONFLICT = "SYSTEM_ATTRIBUTION_CONFLICT";

    private final SessionEventIngestService ingestService;
    private final SystemResolver systemResolver;
    private final SystemScopeService systemScopeService;

    public LegacySessionBridgeService(SessionEventIngestService ingestService,
                                      SystemResolver systemResolver,
                                      SystemScopeService systemScopeService) {
        this.ingestService = ingestService;
        this.systemResolver = systemResolver;
        this.systemScopeService = systemScopeService;
    }

    public SessionEventIngestResult ingest(LegacySessionBridgeRequest request,
                                           CurrentUserPrincipal principal) {
        if (request == null || request.event() == null) {
            throw new LegacySessionBridgeException(
                    HttpStatus.BAD_REQUEST,
                    IDENTITY_REQUIRED,
                    "LEGACY_BRIDGE_IDENTITY_REQUIRED: the legacy entry only accepts "
                            + "{systemKey, event} with a canonical event envelope");
        }
        String claimedSystem = trimToNull(request.systemKey());
        if (claimedSystem == null) {
            throw new LegacySessionBridgeException(
                    HttpStatus.BAD_REQUEST,
                    IDENTITY_REQUIRED,
                    "LEGACY_BRIDGE_IDENTITY_REQUIRED: systemKey is required for the legacy bridge");
        }
        String producer = trimToNull(request.event().producer());
        if (producer == null) {
            throw new LegacySessionBridgeException(
                    HttpStatus.BAD_REQUEST,
                    IDENTITY_REQUIRED,
                    "LEGACY_BRIDGE_IDENTITY_REQUIRED: event.producer is required for the legacy bridge");
        }

        SystemResolution resolution = systemResolver.resolveProducer(producer);
        if (!resolution.matched()) {
            throw new LegacySessionBridgeException(
                    HttpStatus.BAD_REQUEST,
                    PRODUCER_UNREGISTERED,
                    "PRODUCER_UNREGISTERED: producer '" + producer + "' is not registered");
        }
        if (!resolution.systemKey().equals(claimedSystem)) {
            throw new LegacySessionBridgeException(
                    HttpStatus.CONFLICT,
                    SYSTEM_ATTRIBUTION_CONFLICT,
                    "SYSTEM_ATTRIBUTION_CONFLICT: producer '" + producer + "' is registered under '"
                            + resolution.systemKey() + "' but the body claims '" + claimedSystem + "'");
        }
        Set<String> visibleKeys = systemScopeService.visibleSystemKeys(
                principal, com.observability.security.PermissionCodes.OBS_ADMIN_DIAGNOSTICS);
        if (visibleKeys == null || !visibleKeys.contains(claimedSystem)) {
            throw new AccessDeniedException(
                    "LEGACY_BRIDGE_SYSTEM_SCOPE_NOT_GRANTED: system '" + claimedSystem
                            + "' is not granted to the current principal");
        }
        return ingestService.ingest(request.event());
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
