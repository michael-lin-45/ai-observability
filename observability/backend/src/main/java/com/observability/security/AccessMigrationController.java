package com.observability.security;

import com.observability.dto.ApiResponse;
import com.observability.model.ObsAccessMigration;
import com.observability.security.dto.HistoricalAdjudicationResolveRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Controlled staged-migration endpoints for Topic 87 paired authorization cutover. */
@RestController
@RequestMapping("/api/v1/security/access-migration")
public class AccessMigrationController {

    private final AccessMigrationService migrationService;

    public AccessMigrationController(AccessMigrationService migrationService) {
        this.migrationService = migrationService;
    }

    @PostMapping("/baseline")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<AccessMigrationService.BaselineReport> captureBaseline(
            @AuthenticationPrincipal CurrentUserPrincipal actor) {
        return ApiResponse.ok(migrationService.captureBaseline(actor));
    }

    @PostMapping("/{batchId}/expand")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<AccessMigrationService.ExpandReport> expand(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable String batchId) {
        return ApiResponse.ok(migrationService.expandLegacyPairs(actor, batchId));
    }

    @PostMapping("/{batchId}/shadow-diff")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<AccessMigrationService.ShadowDiffReport> shadowDiff(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable String batchId) {
        return ApiResponse.ok(migrationService.runShadowDiff(actor, batchId, null, null));
    }

    @PostMapping("/{batchId}/cutover")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<AccessMigrationService.CutoverReport> cutover(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable String batchId) {
        return ApiResponse.ok(migrationService.cutover(actor, batchId));
    }

    @PostMapping("/{batchId}/abandon")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<AccessMigrationService.AbandonReport> abandon(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable String batchId) {
        return ApiResponse.ok(migrationService.abandonBatch(actor, batchId));
    }

    @GetMapping("/historical-direct-audit")
    @PreAuthorize("hasAuthority('OBS_ROLE_READ')")
    public ApiResponse<AccessMigrationService.HistoricalDirectAuditReport> historicalDirectAudit(
            @AuthenticationPrincipal CurrentUserPrincipal actor) {
        return ApiResponse.ok(migrationService.auditHistoricalMixedDirectRecords(actor));
    }

    @PostMapping("/historical-direct-audit/{pairId}/resolve")
    @PreAuthorize("hasAuthority('OBS_ROLE_WRITE')")
    public ApiResponse<AccessMigrationService.HistoricalAdjudicationResolveReport> resolveHistoricalAdjudication(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long pairId,
            @RequestBody HistoricalAdjudicationResolveRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(migrationService.resolveHistoricalAdjudication(actor, pairId, request, httpRequest));
    }

    @GetMapping("/{batchId}")
    @PreAuthorize("hasAuthority('OBS_ROLE_READ')")
    public ApiResponse<ObsAccessMigration> status(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable String batchId) {
        return ApiResponse.ok(migrationService.getBatch(actor, batchId));
    }
}
