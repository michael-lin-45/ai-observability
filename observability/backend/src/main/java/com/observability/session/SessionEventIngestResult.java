package com.observability.session;

public record SessionEventIngestResult(
        SessionEventIngestOutcome outcome,
        String eventId,
        String reasonCode) {

    static SessionEventIngestResult accepted(String eventId) {
        return new SessionEventIngestResult(SessionEventIngestOutcome.ACCEPTED, eventId, null);
    }

    static SessionEventIngestResult duplicate(String eventId) {
        return new SessionEventIngestResult(SessionEventIngestOutcome.DUPLICATE, eventId, null);
    }

    static SessionEventIngestResult invalid(String eventId, String reasonCode) {
        return new SessionEventIngestResult(SessionEventIngestOutcome.INVALID, eventId, reasonCode);
    }

    static SessionEventIngestResult conflict(String eventId) {
        return new SessionEventIngestResult(
                SessionEventIngestOutcome.SEQUENCE_CONFLICT,
                eventId,
                "SEQUENCE_CONFLICT");
    }

    static SessionEventIngestResult eventConflict(String eventId, String reason) {
        return new SessionEventIngestResult(SessionEventIngestOutcome.EVENT_CONFLICT, eventId, reason);
    }

    static SessionEventIngestResult unsupportedSchema(String eventId) {
        return new SessionEventIngestResult(
                SessionEventIngestOutcome.UNSUPPORTED_SCHEMA,
                eventId,
                "UNSUPPORTED_SCHEMA");
    }
}
