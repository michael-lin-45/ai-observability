package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.security.CurrentUserPrincipal;
import com.observability.service.AuthorizedSystemSettings;
import com.observability.service.SettingsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.List;
import java.util.Map;

/**
 * 系统设置控制器
 *
 * GET /api/v1/settings/collection — 采集配置
 * GET /api/v1/settings/storage    — 存储配置
 */
@RestController
@RequestMapping("/api/v1/settings")
public class SettingsController {

    private final SettingsService settingsService;
    private AuthorizedSystemSettings authorizedSystemSettings;

    public SettingsController(SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @Autowired(required = false)
    void setAuthorizedSystemSettings(AuthorizedSystemSettings authorizedSystemSettings) {
        this.authorizedSystemSettings = authorizedSystemSettings;
    }

    /**
     * 系统设置聚合（20260828 补根端点）：前端 SettingsPage 一次拉取
     * { collection: {...}, storage: {...} } 两块数据，此前仅有子路径导致
     * GET /api/v1/settings 404、设置页显示"暂无设置数据"。
     */
    @GetMapping("/systems")
    @PreAuthorize("hasAuthority('OBS_SETTINGS_READ')")
    public ApiResponse<List<Map<String, Object>>> systems() {
        return ApiResponse.ok(authorizedSystems());
    }

    @GetMapping
    @PreAuthorize("hasAuthority('OBS_SETTINGS_READ')")
    public ApiResponse<Map<String, Object>> getSettings() {
        try {
            Map<String, Object> collection = settingsService.getCollectionConfig();
            Map<String, Object> storage = settingsService.getStorageConfig();
            return ApiResponse.ok(Map.of(
                    "collection", collection,
                    "storage", storage,
                    "redactUserData", settingsService.isRedactUserData(),
                    "aiInsightsEnabled", settingsService.isAiInsightsEnabled(),
                    "displayOptions", settingsService.getDisplayOptions(),
                    "authorizedSystems", authorizedSystems()));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to fetch settings: " + e.getMessage());
        }
    }

    /**
     * 更新本次运行的系统设置。
     */
    @PatchMapping
    @PreAuthorize("hasAuthority('OBS_SETTINGS_WRITE')")
    public ApiResponse<Map<String, Object>> patchSettings(@RequestBody Map<String, Object> body) {
        try {
            if (body != null && body.containsKey("redactUserData")) {
                Object raw = body.get("redactUserData");
                boolean enabled = raw instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(raw));
                settingsService.setRedactUserData(enabled);
            }
            if (body != null && body.containsKey("aiInsightsEnabled")) {
                Object raw = body.get("aiInsightsEnabled");
                boolean enabled = raw instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(raw));
                settingsService.setAiInsightsEnabled(enabled);
            }
            if (body != null && body.get("displayOptions") instanceof Map<?, ?> displayOptions) {
                settingsService.updateDisplayOptions(displayOptions);
            }
            if (body != null && body.get("authorizedSystems") instanceof List<?> rows) {
                CurrentUserPrincipal principal = currentUser();
                if (authorizedSystemSettings != null && principal != null) {
                    authorizedSystemSettings.update(principal, rows);
                }
            }
            return getSettings();
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to update settings: " + e.getMessage());
        }
    }

    private List<Map<String, Object>> authorizedSystems() {
        CurrentUserPrincipal principal = currentUser();
        if (authorizedSystemSettings == null || principal == null) {
            return List.of();
        }
        return authorizedSystemSettings.list(principal);
    }

    private static CurrentUserPrincipal currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUserPrincipal principal) {
            return principal;
        }
        return null;
    }

    /**
     * 获取采集配置
     */
    @GetMapping("/collection")
    @PreAuthorize("hasAuthority('OBS_SETTINGS_READ')")
    public ApiResponse<Map<String, Object>> getCollectionConfig() {
        try {
            Map<String, Object> config = settingsService.getCollectionConfig();
            return ApiResponse.ok(config);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to fetch collection settings: " + e.getMessage());
        }
    }

    /**
     * 获取存储配置
     */
    @GetMapping("/storage")
    @PreAuthorize("hasAuthority('OBS_SETTINGS_READ')")
    public ApiResponse<Map<String, Object>> getStorageConfig() {
        try {
            Map<String, Object> config = settingsService.getStorageConfig();
            return ApiResponse.ok(config);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to fetch storage settings: " + e.getMessage());
        }
    }
}
