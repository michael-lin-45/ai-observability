package com.observability.ingest;

import com.observability.dto.ApiResponse;
import com.observability.service.BusinessEventService;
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

    private final BusinessEventService businessEventService;

    public PublicBusinessEventController(BusinessEventService businessEventService) {
        this.businessEventService = businessEventService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Void>> ingest(@RequestBody PublicBusinessEventRequest request) {
        String error = PublicBusinessEventValidator.validate(request);
        if (error != null) {
            return ResponseEntity.badRequest().body(ApiResponse.error(40001, error));
        }
        try {
            boolean inserted = businessEventService.ingest(request);
            return ResponseEntity.status(inserted ? HttpStatus.ACCEPTED : HttpStatus.OK)
                    .body(ApiResponse.ok(null, inserted ? "accepted" : "duplicate"));
        } catch (Exception ignored) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ApiResponse.error(500, "ingest failed"));
        }
    }
}
