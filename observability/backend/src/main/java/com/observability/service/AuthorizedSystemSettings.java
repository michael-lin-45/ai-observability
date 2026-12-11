package com.observability.service;

import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Display names and all-systems membership for systems the caller may already read. */
@Service
public class AuthorizedSystemSettings {

    private final ObsSystemRepository systems;
    private final SystemScopeService scopeService;
    private final SettingsService settingsService;

    public AuthorizedSystemSettings(ObsSystemRepository systems, SystemScopeService scopeService,
                                    SettingsService settingsService) {
        this.systems = systems;
        this.scopeService = scopeService;
        this.settingsService = settingsService;
    }

    public List<Map<String, Object>> list(CurrentUserPrincipal principal) {
        Set<String> visible = scopeService.visibleSystemKeys(principal);
        Set<String> excluded = settingsService.excludedFromAll();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ObsSystem system : systems.findAll()) {
            if (system.getSystemKey() == null || !visible.contains(system.getSystemKey())) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("systemKey", system.getSystemKey());
            row.put("displayName", system.getDisplayName() == null ? system.getSystemKey() : system.getDisplayName());
            row.put("includedInAll", !excluded.contains(system.getSystemKey()));
            rows.add(row);
        }
        rows.sort((left, right) -> String.valueOf(left.get("systemKey")).compareTo(String.valueOf(right.get("systemKey"))));
        return rows;
    }

    public Map<String, String> displayNames(CurrentUserPrincipal principal) {
        Map<String, String> names = new LinkedHashMap<>();
        for (Map<String, Object> row : list(principal)) {
            names.put(String.valueOf(row.get("systemKey")), String.valueOf(row.get("displayName")));
        }
        return names;
    }

    public void update(CurrentUserPrincipal principal, List<?> rows) {
        if (principal == null || rows == null) {
            return;
        }
        Set<String> visible = scopeService.visibleSystemKeys(principal);
        Set<String> excluded = new LinkedHashSet<>(settingsService.excludedFromAll());
        Instant now = Instant.now();
        for (Object raw : rows) {
            if (!(raw instanceof Map<?, ?> row)) {
                continue;
            }
            String key = text(row.get("systemKey"));
            if (key == null || !visible.contains(key)) {
                continue;
            }
            systems.findById(key).ifPresent(system -> {
                String displayName = text(row.get("displayName"));
                if (displayName != null && !displayName.equals(system.getDisplayName())) {
                    system.setDisplayName(displayName.length() > 128 ? displayName.substring(0, 128) : displayName);
                    system.setUpdatedAt(now);
                    systems.save(system);
                }
            });
            if (row.get("includedInAll") instanceof Boolean included) {
                if (included) {
                    excluded.remove(key);
                } else {
                    excluded.add(key);
                }
            }
        }
        settingsService.setExcludedFromAll(excluded);
    }

    private static String text(Object value) {
        if (!(value instanceof String text)) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
