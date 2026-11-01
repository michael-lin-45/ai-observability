package com.observability.session;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * HTTP result mapping shared by both ingest controllers (§N.10.2 #4):
 * ACCEPTED 202 / DUPLICATE 200 / INVALID 400 / SEQUENCE_CONFLICT 409 / UNSUPPORTED_SCHEMA 422.
 */
public final class SessionEventHttpResponses {

    private SessionEventHttpResponses() {
    }

    public static ResponseEntity<SessionEventIngestResponse> forOutcome(SessionEventIngestResult result) {
        return of(statusOf(result), codeOf(result), result.eventId(), ingestStatusOf(result), result.reasonCode());
    }

    public static ResponseEntity<SessionEventIngestResponse> of(HttpStatus status,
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

    private static HttpStatus statusOf(SessionEventIngestResult result) {
        return switch (result.outcome()) {
            case ACCEPTED -> HttpStatus.ACCEPTED;
            case DUPLICATE -> HttpStatus.OK;
            case INVALID -> HttpStatus.BAD_REQUEST;
            case SEQUENCE_CONFLICT -> HttpStatus.CONFLICT;
            case EVENT_CONFLICT -> HttpStatus.CONFLICT;
            case UNSUPPORTED_SCHEMA -> HttpStatus.UNPROCESSABLE_ENTITY;
        };
    }

    private static String codeOf(SessionEventIngestResult result) {
        return switch (result.outcome()) {
            case ACCEPTED -> "SESSION_EVENT_ACCEPTED";
            case DUPLICATE -> "SESSION_EVENT_DUPLICATE";
            case INVALID -> "SESSION_EVENT_INVALID";
            case SEQUENCE_CONFLICT -> "SESSION_EVENT_SEQUENCE_CONFLICT";
            case EVENT_CONFLICT -> "SESSION_EVENT_CONFLICT";
            case UNSUPPORTED_SCHEMA -> "SESSION_EVENT_UNSUPPORTED_SCHEMA";
        };
    }

    private static String ingestStatusOf(SessionEventIngestResult result) {
        return switch (result.outcome()) {
            case ACCEPTED -> "ACCEPTED";
            case DUPLICATE -> "DUPLICATE";
            case INVALID, SEQUENCE_CONFLICT, EVENT_CONFLICT -> "REJECTED";
            case UNSUPPORTED_SCHEMA -> "QUARANTINED";
        };
    }
}
