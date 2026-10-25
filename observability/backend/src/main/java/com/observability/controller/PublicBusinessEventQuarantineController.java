package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.ingest.PublicBusinessEventQuarantine;
import com.observability.security.PermissionCodes;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/public-business-event-quarantine")
public class PublicBusinessEventQuarantineController {
    private final PublicBusinessEventQuarantine quarantine;
    public PublicBusinessEventQuarantineController(PublicBusinessEventQuarantine quarantine) {
        this.quarantine = quarantine;
    }
    @GetMapping
    @PreAuthorize("hasAuthority('" + PermissionCodes.OBS_ADMIN_DIAGNOSTICS + "')")
    public ApiResponse<List<PublicBusinessEventQuarantine.Entry>> get() {
        return ApiResponse.ok(quarantine.snapshot());
    }
}
