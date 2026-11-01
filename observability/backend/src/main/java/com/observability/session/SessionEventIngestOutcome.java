package com.observability.session;

public enum SessionEventIngestOutcome {
    ACCEPTED,
    DUPLICATE,
    INVALID,
    EVENT_CONFLICT,
    SEQUENCE_CONFLICT,
    UNSUPPORTED_SCHEMA
}
