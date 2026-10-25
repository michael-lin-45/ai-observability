package com.observability.ingest;

import com.observability.dto.ApiResponse;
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

    public PublicBusinessEventController(PublicBusinessEventQuarantine quarantine) {
        this.quarantine = quarantine;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Void>> ingest(@RequestBody PublicBusinessEventRequest request) {
        String error = PublicBusinessEventValidator.validate(request);
        if (error != null) {
            return ResponseEntity.badRequest().body(ApiResponse.error(40001, error));
        }
        try {
            quarantine.record(request.getEventType());
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .body(ApiResponse.ok(null, "quarantined"));
        } catch (Exception ignored) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.error(50301, "quarantine unavailable"));
        }
    }
}
