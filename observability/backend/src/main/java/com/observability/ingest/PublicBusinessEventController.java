package com.observability.ingest;

import com.observability.dto.ApiResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exact anonymous browser business-event ingestion boundary. */
@RestController
@RequestMapping("/api/v1/public/business-events")
public class PublicBusinessEventController {

    private final PublicBusinessEventQuarantine quarantine;
    private final com.observability.service.BusinessEventService admittedEvents;

    @Autowired
    public PublicBusinessEventController(PublicBusinessEventQuarantine quarantine,
                                         com.observability.service.BusinessEventService admittedEvents) {
        this.quarantine = quarantine;
        this.admittedEvents = admittedEvents;
    }

    /** Tests for the unbound boundary do not admit any browser event. */
    PublicBusinessEventController(PublicBusinessEventQuarantine quarantine) {
        this(quarantine, null);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Void>> ingest(@RequestBody PublicBusinessEventRequest request) {
        if (request != null && (request.getSystemKey() != null || request.getProducer() != null)) {
            return ResponseEntity.badRequest().body(ApiResponse.error(40001, "browser events cannot declare routing identity"));
        }
        String error = PublicBusinessEventValidator.validate(request);
        if (error != null) {
            return ResponseEntity.badRequest().body(ApiResponse.error(40001, error));
        }
        try {
            if (admittedEvents != null && admittedEvents.ingestAdmittedBrowserEvent(request)) {
                return ResponseEntity.ok(ApiResponse.ok(null, "admitted"));
            }
            quarantine.record(request.getEventType());
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .body(ApiResponse.ok(null, "quarantined"));
        } catch (Exception ignored) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.error(50301, "quarantine unavailable"));
        }
    }
}
