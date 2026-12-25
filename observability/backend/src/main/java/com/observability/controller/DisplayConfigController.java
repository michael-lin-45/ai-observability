package com.observability.controller;

import com.observability.display.DashboardTemplateService;
import com.observability.display.DisplayConfigConflictException;
import com.observability.display.DisplayConfigDocument;
import com.observability.display.DisplayConfigService;
import com.observability.dto.ApiResponse;
import com.observability.model.ObsDashboardTemplate;
import com.observability.security.CurrentUserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@RestController
@RequestMapping("/api/v1/display-config")
public class DisplayConfigController {

    private final DisplayConfigService displayConfigService;
    private DashboardTemplateService dashboardTemplateService;

    public DisplayConfigController(DisplayConfigService displayConfigService) {
        this.displayConfigService = displayConfigService;
    }

    @Autowired(required = false)
    void setDashboardTemplateService(DashboardTemplateService dashboardTemplateService) {
        this.dashboardTemplateService = dashboardTemplateService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_READ')")
    public ApiResponse<DisplayConfigDocument> get() {
        DisplayConfigDocument doc = displayConfigService.getOrCreate();
        if (dashboardTemplateService != null) {
            CurrentUserPrincipal principal = currentPrincipal();
            if (principal != null) {
                DashboardTemplateService.ResolvedTemplateChoice choice =
                        dashboardTemplateService.resolveEffectiveTemplateOnly(principal.getUserId());
                if (!choice.systemDefault() && choice.payload() != null) {
                    return ApiResponse.ok(new DisplayConfigDocument(
                            doc.schemaVersion(),
                            doc.version(),
                            choice.payload().toDashboardSpec(),
                            doc.monitor()));
                }
            }
        }
        return ApiResponse.ok(doc);
    }

    @GetMapping("/capabilities")
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_READ')")
    public ApiResponse<java.util.Map<String, Object>> capabilities() {
        return ApiResponse.ok(java.util.Map.of("schemaVersions", java.util.List.of(1, 2),
                "bilingualAliases", true, "versionCheckedSave", true));
    }

    @PutMapping
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_WRITE')")
    public ApiResponse<DisplayConfigDocument> put(@RequestBody DisplayConfigDocument body) {
        if (dashboardTemplateService != null) {
            HttpServletRequest req = currentRequest();
            if (req != null) {
                String templateCode = req.getParameter("templateCode");
                String templateId = req.getParameter("templateId");
                if (templateCode != null && !templateCode.isBlank()
                        && !ObsDashboardTemplate.DEFAULT_CODE.equalsIgnoreCase(templateCode.trim())) {
                    return ApiResponse.error(409, "LEGACY_PUT_NON_DEFAULT_FORBIDDEN");
                }
                if (templateId != null && !templateId.isBlank()) {
                    ObsDashboardTemplate def = dashboardTemplateService.ensureDefaultTemplateMigrated();
                    if (!String.valueOf(def.getId()).equals(templateId.trim())) {
                        return ApiResponse.error(409, "LEGACY_PUT_NON_DEFAULT_FORBIDDEN");
                    }
                }
            }
            CurrentUserPrincipal principal = currentPrincipal();
            if (principal != null) {
                DashboardTemplateService.ResolvedTemplateChoice choice =
                        dashboardTemplateService.resolveEffectiveTemplateOnly(principal.getUserId());
                if (!choice.systemDefault()) {
                    return ApiResponse.error(409, "LEGACY_PUT_NON_DEFAULT_FORBIDDEN");
                }
            }
        }
        try {
            DisplayConfigDocument saved = displayConfigService.save(body);
            if (dashboardTemplateService != null) {
                CurrentUserPrincipal principal = currentPrincipal();
                dashboardTemplateService.syncDefaultFromLegacy(
                        saved.dashboard(),
                        principal == null ? "legacy-display-config" : principal.getUsername());
            }
            return ApiResponse.ok(saved);
        } catch (DisplayConfigConflictException ex) {
            return ApiResponse.error(409, ex.getMessage());
        } catch (IllegalArgumentException ex) {
            return ApiResponse.error(400, ex.getMessage());
        }
    }

    private static CurrentUserPrincipal currentPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CurrentUserPrincipal principal) {
            return principal;
        }
        return null;
    }

    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }
}
