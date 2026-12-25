package com.observability.controller;

import com.observability.display.DashboardTemplateDtos.*;
import com.observability.display.DashboardTemplateException;
import com.observability.display.DashboardTemplateService;
import com.observability.dto.ApiResponse;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeRequestParser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dashboard multi-template lifecycle, priority bindings, system capabilities,
 * and runtime effective layout endpoints (Topic 87 P4).
 */
@RestController
@RequestMapping("/api/v1")
public class DashboardTemplateController {

    private final DashboardTemplateService templateService;

    public DashboardTemplateController(DashboardTemplateService templateService) {
        this.templateService = templateService;
    }

    @GetMapping("/dashboard/effective")
    @PreAuthorize("hasAuthority('OBS_DASHBOARD_READ')")
    public ApiResponse<EffectiveDashboardResponse> getEffectiveDashboard(
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest request) {
        // D05: client can NEVER force targetUserId or templateId
        if (request.getParameter("targetUserId") != null || request.getParameter("templateId") != null) {
            throw DashboardTemplateException.forbidden("TEMPLATE_OVERRIDE_FORBIDDEN",
                    "Client parameters targetUserId and templateId are not permitted");
        }
        SystemScopeRequestParser.ParsedScopeRequest parsed = SystemScopeRequestParser.parseGetRequest(request);
        return ApiResponse.ok(templateService.resolveEffective(principal, parsed, request));
    }

    @GetMapping("/dashboard-templates")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_READ')")
    public ApiResponse<List<TemplateSummaryResponse>> listTemplates() {
        return ApiResponse.ok(templateService.listTemplates());
    }

    @GetMapping("/dashboard-templates/{id}")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_READ')")
    public ApiResponse<TemplateDetailResponse> getTemplate(@PathVariable Long id) {
        return ApiResponse.ok(templateService.getTemplate(id));
    }

    @PostMapping("/dashboard-templates")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_WRITE')")
    public ApiResponse<TemplateDetailResponse> createTemplate(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @RequestBody CreateTemplateRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.createTemplate(actor, request, httpRequest));
    }

    @PostMapping("/dashboard-templates/{id}/clone")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_WRITE')")
    public ApiResponse<TemplateDetailResponse> cloneTemplate(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody CloneTemplateRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.cloneTemplate(actor, id, request, httpRequest));
    }

    @PutMapping("/dashboard-templates/{id}/draft")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_WRITE')")
    public ApiResponse<TemplateDetailResponse> saveDraft(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody SaveDraftRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.saveDraft(actor, id, request, httpRequest));
    }

    @PostMapping("/dashboard-templates/{id}/import")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_WRITE')")
    public ApiResponse<TemplateDetailResponse> importTemplate(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody ImportTemplateRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.importTemplate(actor, id, request, httpRequest));
    }

    @GetMapping("/dashboard-templates/{id}/export")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_WRITE')")
    public ApiResponse<ExportTemplateResponse> exportTemplate(@PathVariable Long id) {
        return ApiResponse.ok(templateService.exportTemplate(id));
    }

    @PostMapping("/dashboard-templates/{id}/preview")
    @PreAuthorize("hasAnyAuthority('OBS_DASHBOARD_TEMPLATE_PUBLISH', 'OBS_DISPLAY_CONFIG_WRITE')")
    public ApiResponse<PreviewResponse> previewPublish(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody(required = false) PreviewRequest request) {
        return ApiResponse.ok(templateService.previewPublish(actor, id, request));
    }

    @PostMapping("/dashboard-templates/{id}/publish")
    @PreAuthorize("hasAuthority('OBS_DASHBOARD_TEMPLATE_PUBLISH')")
    public ApiResponse<PublishResponse> publishTemplate(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody PublishRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.publish(actor, id, request, httpRequest));
    }

    @GetMapping("/dashboard-templates/{id}/versions")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_READ')")
    public ApiResponse<List<TemplateVersionResponse>> listVersions(@PathVariable Long id) {
        return ApiResponse.ok(templateService.listVersions(id));
    }

    @PostMapping("/dashboard-templates/{id}/rollback")
    @PreAuthorize("hasAuthority('OBS_DASHBOARD_TEMPLATE_PUBLISH')")
    public ApiResponse<PublishResponse> rollbackTemplate(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody RollbackRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.rollback(actor, id, request, httpRequest));
    }

    @GetMapping("/dashboard-templates/{id}/impact")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_READ')")
    public ApiResponse<TemplateImpactResponse> getImpact(@PathVariable Long id) {
        return ApiResponse.ok(templateService.getImpact(id));
    }

    @PostMapping("/dashboard-templates/{id}/disable")
    @PreAuthorize("hasAuthority('OBS_DASHBOARD_TEMPLATE_PUBLISH')")
    public ApiResponse<TemplateSummaryResponse> disableTemplate(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            @RequestBody(required = false) DisableRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.disableTemplate(actor, id, request, httpRequest));
    }

    @DeleteMapping("/dashboard-templates/{id}")
    @PreAuthorize("hasAuthority('OBS_DASHBOARD_TEMPLATE_PUBLISH')")
    public ApiResponse<Void> deleteTemplate(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable Long id,
            HttpServletRequest httpRequest) {
        templateService.deleteTemplate(actor, id, httpRequest);
        return ApiResponse.ok(null);
    }

    @GetMapping("/dashboard-bindings")
    @PreAuthorize("hasAnyAuthority('OBS_DISPLAY_CONFIG_READ', 'OBS_ROLE_READ', 'OBS_USER_READ')")
    public ApiResponse<BindingsListResponse> listBindings(
            @AuthenticationPrincipal CurrentUserPrincipal actor) {
        return ApiResponse.ok(templateService.listBindings(actor));
    }

    @PutMapping("/dashboard-bindings/{kind}/{id}")
    @PreAuthorize("hasAuthority('OBS_DASHBOARD_TEMPLATE_ASSIGN')")
    public ApiResponse<BindingItemResponse> putBinding(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable String kind,
            @PathVariable Long id,
            @RequestBody PutBindingRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.putBinding(actor, kind, id, request, httpRequest));
    }

    @DeleteMapping("/dashboard-bindings/{kind}/{id}")
    @PreAuthorize("hasAuthority('OBS_DASHBOARD_TEMPLATE_ASSIGN')")
    public ApiResponse<Void> deleteBinding(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable String kind,
            @PathVariable Long id,
            HttpServletRequest httpRequest) {
        templateService.deleteBinding(actor, kind, id, httpRequest);
        return ApiResponse.ok(null);
    }

    @GetMapping("/system-capabilities")
    @PreAuthorize("hasAnyAuthority('OBS_DISPLAY_CONFIG_READ', 'OBS_DASHBOARD_READ')")
    public ApiResponse<List<SystemCapabilityResponse>> listSystemCapabilities(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @RequestParam(required = false) String systemKey) {
        return ApiResponse.ok(templateService.listSystemCapabilities(actor, systemKey));
    }

    @PutMapping("/system-capabilities/{systemKey}")
    @PreAuthorize("hasAnyAuthority('OBS_SETTINGS_WRITE', 'OBS_DISPLAY_CONFIG_WRITE')")
    public ApiResponse<List<SystemCapabilityResponse>> upsertSystemCapabilities(
            @AuthenticationPrincipal CurrentUserPrincipal actor,
            @PathVariable String systemKey,
            @RequestBody UpsertSystemCapabilitiesRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(templateService.upsertSystemCapabilities(actor, systemKey, request, httpRequest));
    }

    @ExceptionHandler(DashboardTemplateException.class)
    public ResponseEntity<ApiResponse<Map<String, Object>>> handleTemplateException(DashboardTemplateException ex) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("errorCode", ex.getCode());
        if (!ex.getDetails().isEmpty()) {
            data.putAll(ex.getDetails());
        }
        ApiResponse<Map<String, Object>> body = new ApiResponse<>(
                ex.getStatus().value(), ex.getCode(), data);
        return ResponseEntity.status(ex.getStatus()).body(body);
    }
}
