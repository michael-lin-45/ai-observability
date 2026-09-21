package com.observability.ingest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.observability.dto.BusinessEventIngestRequest;

/** Strict DTO for the anonymous browser event boundary. */
@JsonIgnoreProperties(ignoreUnknown = false)
public class PublicBusinessEventRequest extends BusinessEventIngestRequest {

    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("unknown field: " + name);
    }
}
