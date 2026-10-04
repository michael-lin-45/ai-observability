package com.observability.session;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Machine ingest entry (IngestTokenFilter authority, CSRF ignored). Response shaping is shared
 * with the legacy human bridge POST through {@link SessionEventHttpResponses} (§N.10.2 #4):
 * the two entrances must never drift apart on status codes or body codes.
 */
@RestController
@RequestMapping("/api/v1/sessions/events")
public class SessionEventIngestController {

    private final SessionEventIngestService ingestService;

    public SessionEventIngestController(SessionEventIngestService ingestService) {
        this.ingestService = ingestService;
    }

    @PostMapping
    public ResponseEntity<SessionEventIngestResponse> ingest(
            @RequestBody SessionEventIngestRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey) {
        if (idempotencyKey != null && !idempotencyKey.equals(expectedIdempotencyKey(request))) {
            return SessionEventHttpResponses.of(
                    HttpStatus.BAD_REQUEST,
                    "SESSION_EVENT_INVALID_IDEMPOTENCY_KEY",
                    request == null ? null : request.eventId(),
                    "REJECTED",
                    "IDEMPOTENCY_KEY_MISMATCH");
        }
        return SessionEventHttpResponses.forOutcome(ingestService.ingest(request));
    }

    private static String expectedIdempotencyKey(SessionEventIngestRequest request) {
        if (request == null || request.producer() == null || request.eventId() == null) {
            return "";
        }
        return request.producer() + ":" + request.eventId();
    }
}
