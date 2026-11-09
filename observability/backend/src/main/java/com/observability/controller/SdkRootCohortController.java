package com.observability.controller;

import com.observability.metrics.SdkRootCohortQuery;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@ConditionalOnProperty(name=SdkRootCohortQuery.ENABLED,havingValue="true")
public class SdkRootCohortController {
    public static final String PATH = "/internal/v1/sdk-root-cohort";
    private final SdkRootCohortQuery intake;

    public SdkRootCohortController(SdkRootCohortQuery intake) { this.intake=intake; }

    @PostMapping(value=PATH,consumes="application/json")
    public ResponseEntity<Void> accept(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong()>SdkRootCohortQuery.MAX_BODY) return ResponseEntity.status(413).build();
        byte[] body=request.getInputStream().readNBytes(SdkRootCohortQuery.MAX_BODY+1);
        if(body.length>SdkRootCohortQuery.MAX_BODY) return ResponseEntity.status(413).build();
        try {
            String receipt=intake.accept(body,request.getHeader("Idempotency-Key"),request.getHeader("X-Sdk-Root-Cohort-Signature"));
            return ResponseEntity.accepted().header("X-Sdk-Root-Cohort-Receipt",receipt).build();
        } catch (SecurityException denied) {
            return ResponseEntity.status(403).build();
        } catch (IllegalArgumentException invalid) {
            return ResponseEntity.badRequest().build();
        } catch (org.springframework.dao.DataAccessException unavailable) {
            return ResponseEntity.status(503).build();
        }
    }
}
