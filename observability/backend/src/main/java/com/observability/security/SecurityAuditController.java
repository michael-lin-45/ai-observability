package com.observability.security;

import com.observability.dto.ApiResponse;
import com.observability.security.dto.PageResponse;
import com.observability.security.dto.SecurityAuditResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** Read-only sanitized security audit query endpoint. */
@RestController
@RequestMapping("/api/v1/security/audit-events")
public class SecurityAuditController {

    private final SecurityAuditService service;

    public SecurityAuditController(SecurityAuditService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('OBS_SECURITY_AUDIT_READ')")
    public ApiResponse<PageResponse<SecurityAuditResponse>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String actorUsername,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to) {
        return ApiResponse.ok(service.list(page, size, actorUsername, action, targetType, outcome, from, to));
    }
}
