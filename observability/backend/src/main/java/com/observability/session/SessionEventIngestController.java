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
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;

    public SessionEventIngestController(SessionEventIngestService ingestService, com.fasterxml.jackson.databind.ObjectMapper mapper) {
        this.ingestService = ingestService;
        this.mapper = mapper;
    }

    @PostMapping("/batch")
    public ResponseEntity<SessionEventIngestResponse> ingestBatch(@RequestBody com.fasterxml.jackson.databind.JsonNode payload,
            @RequestHeader(name="X-OpenJiuwen-Root-Cancel",required=false) String rootCancelBoundary) {
        if (rootCancelBoundary != null && !"1".equals(rootCancelBoundary)) return invalidCapability(null);
        if (payload == null || !payload.isArray() || payload.isEmpty() || payload.size() > 100
                || payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 1_048_576) {
            return SessionEventHttpResponses.of(HttpStatus.BAD_REQUEST, "SESSION_EVENT_BATCH_INVALID", null, "REJECTED", "BATCH_LIMIT_OR_SHAPE");
        }
        java.util.List<java.util.Map<String, Object>> results = new java.util.ArrayList<>();
        for (var item : payload) {
            ResponseEntity<SessionEventIngestResponse> response;
            SessionEventIngestRequest request;
            try {
                request = mapper.treeToValue(item, SessionEventIngestRequest.class);
            } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException malformed) {
                String id = ingestService.quarantineMalformedPayload(item, "MALFORMED_PAYLOAD");
                response = SessionEventHttpResponses.of(HttpStatus.UNPROCESSABLE_ENTITY, "SESSION_EVENT_MALFORMED",
                        id, "QUARANTINED", "MALFORMED_PAYLOAD");
                results.add(batchResult(response));
                continue;
            }
            try {
                var outcome = rootCancelBoundary == null ? ingestService.ingest(request) : ingestService.ingest(request, true);
                if (outcome.outcome() == SessionEventIngestOutcome.INVALID) {
                    String id = ingestService.quarantineMalformedPayload(item, "INVALID_PAYLOAD");
                    response = SessionEventHttpResponses.of(HttpStatus.UNPROCESSABLE_ENTITY, "SESSION_EVENT_INVALID",
                            id, "QUARANTINED", "INVALID_PAYLOAD");
                } else {
                    response = SessionEventHttpResponses.forOutcome(outcome);
                }
            } catch (com.observability.ingest.BankInputExecutionIdentity.ScopeDenied denied) {
                response = SessionEventHttpResponses.of(HttpStatus.FORBIDDEN, "SESSION_EVENT_SCOPE_DENIED",request.eventId(),"REJECTED",denied.getReason());
            } catch (SessionEventIngestService.SpringAttemptScopeDenied denied) {
                response = SessionEventHttpResponses.of(HttpStatus.FORBIDDEN, "SESSION_EVENT_SCOPE_DENIED",
                        request.eventId(), "REJECTED", denied.getReason());
            }
            results.add(batchResult(response));
        }
        return ResponseEntity.status(HttpStatus.MULTI_STATUS).body(new SessionEventIngestResponse(
                "SESSION_EVENT_BATCH_PROCESSED", java.util.Map.of("results", results)));
    }

    public ResponseEntity<SessionEventIngestResponse> ingestBatch(com.fasterxml.jackson.databind.JsonNode payload) {
        return ingestBatch(payload, null);
    }

    private static java.util.Map<String, Object> batchResult(ResponseEntity<SessionEventIngestResponse> response) {
        return java.util.Map.of("http_status", response.getStatusCode().value(), "result", response.getBody());
    }

    @PostMapping
    public ResponseEntity<SessionEventIngestResponse> ingest(
            @RequestBody SessionEventIngestRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(name="X-OpenJiuwen-Root-Cancel",required=false) String rootCancelBoundary) {
        if (rootCancelBoundary != null && !"1".equals(rootCancelBoundary)) return invalidCapability(request);
        if (idempotencyKey != null && !idempotencyKey.equals(expectedIdempotencyKey(request))) {
            return SessionEventHttpResponses.of(
                    HttpStatus.BAD_REQUEST,
                    "SESSION_EVENT_INVALID_IDEMPOTENCY_KEY",
                    request == null ? null : request.eventId(),
                    "REJECTED",
                    "IDEMPOTENCY_KEY_MISMATCH");
        }
        return SessionEventHttpResponses.forOutcome(rootCancelBoundary == null
                ? ingestService.ingest(request) : ingestService.ingest(request, true));
    }

    public ResponseEntity<SessionEventIngestResponse> ingest(SessionEventIngestRequest request, String idempotencyKey) {
        return ingest(request, idempotencyKey, null);
    }

    private static ResponseEntity<SessionEventIngestResponse> invalidCapability(SessionEventIngestRequest request) {
        return SessionEventHttpResponses.forOutcome(SessionEventIngestResult.invalid(
                request == null ? null : request.eventId(), "ROOT_CANCEL_CAPABILITY_INVALID"));
    }

    private static String expectedIdempotencyKey(SessionEventIngestRequest request) {
        if (request == null || request.producer() == null || request.eventId() == null) {
            return "";
        }
        return request.producer() + ":" + request.eventId();
    }
}
