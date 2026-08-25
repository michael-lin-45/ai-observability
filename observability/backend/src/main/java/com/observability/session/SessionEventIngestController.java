package com.observability.session;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
            return response(
                    HttpStatus.BAD_REQUEST,
                    "SESSION_EVENT_INVALID_IDEMPOTENCY_KEY",
                    request == null ? null : request.eventId(),
                    "REJECTED",
                    "IDEMPOTENCY_KEY_MISMATCH");
        }

        SessionEventIngestResult result = ingestService.ingest(request);
        return switch (result.outcome()) {
            case ACCEPTED -> response(
                    HttpStatus.ACCEPTED,
                    "SESSION_EVENT_ACCEPTED",
                    result.eventId(),
                    "ACCEPTED",
                    null);
            case DUPLICATE -> response(
                    HttpStatus.OK,
                    "SESSION_EVENT_DUPLICATE",
                    result.eventId(),
                    "DUPLICATE",
                    null);
            case INVALID -> response(
                    HttpStatus.BAD_REQUEST,
                    "SESSION_EVENT_INVALID",
                    result.eventId(),
                    "REJECTED",
                    result.reasonCode());
            case SEQUENCE_CONFLICT -> response(
                    HttpStatus.CONFLICT,
                    "SESSION_EVENT_SEQUENCE_CONFLICT",
                    result.eventId(),
                    "REJECTED",
                    result.reasonCode());
            case UNSUPPORTED_SCHEMA -> response(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "SESSION_EVENT_UNSUPPORTED_SCHEMA",
                    result.eventId(),
                    "QUARANTINED",
                    result.reasonCode());
        };
    }

    private static String expectedIdempotencyKey(SessionEventIngestRequest request) {
        if (request == null || request.producer() == null || request.eventId() == null) {
            return "";
        }
        return request.producer() + ":" + request.eventId();
    }

    private static ResponseEntity<SessionEventIngestResponse> response(
            HttpStatus status,
            String code,
            String eventId,
            String ingestStatus,
            String reasonCode) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event_id", eventId);
        data.put("ingest_status", ingestStatus);
        if (reasonCode != null) {
            data.put("reason_code", reasonCode);
        }
        return ResponseEntity.status(status).body(new SessionEventIngestResponse(code, data));
    }
}
