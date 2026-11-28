package com.observability.controller;

import com.observability.display.DisplayConfigConflictException;
import com.observability.display.DisplayConfigDocument;
import com.observability.display.DisplayConfigService;
import com.observability.dto.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.prepost.PreAuthorize;

@RestController
@RequestMapping("/api/v1/display-config")
public class DisplayConfigController {

    private final DisplayConfigService displayConfigService;

    public DisplayConfigController(DisplayConfigService displayConfigService) {
        this.displayConfigService = displayConfigService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('OBS_DISPLAY_CONFIG_READ')")
    public ApiResponse<DisplayConfigDocument> get() {
        return ApiResponse.ok(displayConfigService.getOrCreate());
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
        try {
            return ApiResponse.ok(displayConfigService.save(body));
        } catch (DisplayConfigConflictException ex) {
            return ApiResponse.error(409, ex.getMessage());
        } catch (IllegalArgumentException ex) {
            return ApiResponse.error(400, ex.getMessage());
        }
    }
}
