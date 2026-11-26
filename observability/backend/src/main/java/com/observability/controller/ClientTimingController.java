package com.observability.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.observability.dto.ApiResponse;
import com.observability.ingest.ClientTimingBindingVerifier;
import com.observability.ingest.ClientTimingEventWriter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** The request can report milliseconds only for the completed turn in its binding. */
@RestController
@ConditionalOnProperty(name = "observability.client-timing.enabled", havingValue = "true")
public class ClientTimingController {
    public static final String PATH = "/api/v1/ingest/client-timing";

    private final ClientTimingBindingVerifier verifier;
    private final ClientTimingEventWriter writer;

    public ClientTimingController(ClientTimingBindingVerifier verifier, ClientTimingEventWriter writer) {
        this.verifier = verifier;
        this.writer = writer;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<ClientTimingEventWriter.Receipt>> accept(@RequestBody JsonNode request) {
        if (!request.isObject() || request.size() != 3 || !request.path("binding").isTextual()
                || !request.path("result").isTextual() || !"completed".equals(request.path("result").textValue())
                || !request.path("durationMs").isIntegralNumber() || !request.path("durationMs").canConvertToLong()) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "Invalid client timing"));
        }
        long duration = request.path("durationMs").longValue();
        if (duration < 0 || duration > 3_600_000) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "Invalid client timing"));
        }
        try {
            var turn = verifier.verify(request.path("binding").textValue());
            return ResponseEntity.ok(ApiResponse.ok(writer.write(turn, duration, Instant.now())));
        } catch (ClientTimingBindingVerifier.InvalidBinding unverified) {
            return ResponseEntity.status(401).body(ApiResponse.error(401, "Client timing binding rejected"));
        } catch (ClientTimingEventWriter.ConflictingTiming | DataIntegrityViolationException conflict) {
            return ResponseEntity.status(409).body(ApiResponse.error(409, "Client timing already accepted"));
        }
    }
}
