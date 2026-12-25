package com.observability.service;

import com.observability.ingest.ObsSystem;
import com.observability.ingest.ObsSystemProducer;
import com.observability.ingest.ObsSystemProducerRepository;
import com.observability.ingest.ObsSystemRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Display names, read-only producer identifiers, and all-systems membership for systems the caller may already read. */
@Service
public class AuthorizedSystemSettings {

    public static final Map<String, String> DEFAULT_DISPLAY_NAMES = Map.of(
            "credit-mall-lc", "积分商城-LangGraph",
            "jiuwenclaw", "WorkSwarm助手",
            "mbank-demo", "手机银行-Spring AI",
            "mobile-bank-jiuwen-java", "手机银行-openJiuwen");

    private static final Map<String, Set<String>> LEGACY_SEED_DISPLAY_NAMES = Map.of(
            "credit-mall-lc", Set.of("credit-mall-lc", "积分商城 LangGraph"),
            "jiuwenclaw", Set.of("jiuwenclaw", "openJiuwen 高码"),
            "mbank-demo", Set.of("mbank-demo", "手机银行助手 Demo", "手机银行演示系统"),
            "mobile-bank-jiuwen-java", Set.of("mobile-bank-jiuwen-java", "Jiuwen Java 高码银行载体"));

    private final ObsSystemRepository systems;
    private final ObsSystemProducerRepository producers;
    private final SystemScopeService scopeService;
    private final SettingsService settingsService;
    private boolean demo;
    private Map<String, String> overrides = Map.of();

    @Autowired
    void configureNames(org.springframework.core.env.Environment environment) {
        demo = environment.getProperty("observability.demo.seed-systems", Boolean.class, false);
        overrides = org.springframework.boot.context.properties.bind.Binder.get(environment)
                .bind("observability.systems.display-name-overrides",
                        org.springframework.boot.context.properties.bind.Bindable.mapOf(String.class, String.class))
                .orElse(Map.of());
    }

    public AuthorizedSystemSettings(ObsSystemRepository systems, SystemScopeService scopeService,
                                    SettingsService settingsService) {
        this(systems, null, scopeService, settingsService);
    }

    @Autowired
    public AuthorizedSystemSettings(ObsSystemRepository systems, ObsSystemProducerRepository producers,
                                    SystemScopeService scopeService, SettingsService settingsService) {
        this.systems = systems;
        this.producers = producers;
        this.scopeService = scopeService;
        this.settingsService = settingsService;
    }

    public List<Map<String, Object>> list(CurrentUserPrincipal principal) {
        return listForVisible(scopeService.visibleSystemKeys(
                principal, com.observability.security.PermissionCodes.OBS_SETTINGS_READ));
    }

    private List<Map<String, Object>> listForVisible(Set<String> visible) {
        Map<String, Set<String>> producersBySystem = loadProducersBySystem(visible);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ObsSystem system : systems.findAll()) {
            String key = system.getSystemKey();
            if (key == null || !visible.contains(key)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("systemKey", key);
            row.put("displayName", effectiveDisplayName(system));
            row.put("producers", List.copyOf(producersBySystem.getOrDefault(key, Set.of())));
            row.put("includedInAll", settingsService == null || settingsService.isIncludedInAll(key));
            rows.add(row);
        }
        rows.sort((left, right) -> String.valueOf(left.get("systemKey")).compareTo(String.valueOf(right.get("systemKey"))));
        return rows;
    }

    public Map<String, String> displayNames(CurrentUserPrincipal principal) {
        Map<String, String> names = new LinkedHashMap<>();
        for (Map<String, Object> row : listForVisible(scopeService.visibleSystemKeys(principal))) {
            names.put(String.valueOf(row.get("systemKey")), String.valueOf(row.get("displayName")));
        }
        return names;
    }

    public void update(CurrentUserPrincipal principal, List<?> rows) {
        if (principal == null || rows == null) {
            return;
        }
        Set<String> visible = scopeService.visibleSystemKeys(
                principal, com.observability.security.PermissionCodes.OBS_SETTINGS_WRITE);
        Map<String, Boolean> policyUpdates = new LinkedHashMap<>();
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
                policyUpdates.put(key, included);
            }
        }
        if (settingsService != null && !policyUpdates.isEmpty()) {
            settingsService.updateRollupPolicy(policyUpdates);
        }
    }

    String effectiveDisplayName(ObsSystem system) {
        String key = system.getSystemKey();
        String stored = text(system.getDisplayName());
        String override = key == null ? null : text(overrides.get(key));
        if (override != null) return override;
        if (!demo) return stored == null ? key : stored;
        String defaultName = key == null ? null : DEFAULT_DISPLAY_NAMES.get(key);
        if (stored == null) {
            return defaultName != null ? defaultName : key;
        }
        Set<String> legacyNames = key == null ? null : LEGACY_SEED_DISPLAY_NAMES.get(key);
        if (defaultName != null && legacyNames != null && legacyNames.contains(stored)) {
            return defaultName;
        }
        return stored;
    }

    private Map<String, Set<String>> loadProducersBySystem(Set<String> visible) {
        if (producers == null || visible.isEmpty()) {
            return Map.of();
        }
        Map<String, Set<String>> grouped = new LinkedHashMap<>();
        for (ObsSystemProducer mapping : producers.findAll()) {
            String systemKey = text(mapping.getSystemKey());
            String producer = text(mapping.getProducer());
            if (systemKey != null && producer != null && visible.contains(systemKey)) {
                grouped.computeIfAbsent(systemKey, ignored -> new TreeSet<>()).add(producer);
            }
        }
        return grouped;
    }

    private static String text(Object value) {
        if (!(value instanceof String text)) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
