package com.observability.session;

public enum SessionEventIngestOutcome {
    ACCEPTED,
    DUPLICATE,
    INVALID,
    SEQUENCE_CONFLICT,
    UNSUPPORTED_SCHEMA
}
