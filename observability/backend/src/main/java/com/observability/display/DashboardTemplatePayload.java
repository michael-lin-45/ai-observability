package com.observability.display;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Extended dashboard template layout payload (JSON-compatible with {@link DisplayConfigDocument.DashboardSpec}
 * while adding optional governance metadata for Topic 87 P4).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DashboardTemplatePayload(
        List<TemplateZoneSpec> zones,
        List<String> requiredCapabilities) {

    public DashboardTemplatePayload {
        zones = zones == null ? List.of() : List.copyOf(zones);
        requiredCapabilities = requiredCapabilities == null ? null : List.copyOf(requiredCapabilities);
    }

    public DashboardTemplatePayload(List<TemplateZoneSpec> zones) {
        this(zones, null);
    }

    @JsonCreator
    public static DashboardTemplatePayload fromJson(
            @JsonProperty("zones") List<TemplateZoneSpec> zones,
            @JsonProperty("requiredCapabilities") List<String> requiredCapabilities,
            @JsonProperty("dashboard") DashboardWrapper dashboard) {
        List<TemplateZoneSpec> effectiveZones = zones;
        if ((effectiveZones == null || effectiveZones.isEmpty()) && dashboard != null && dashboard.zones() != null) {
            effectiveZones = dashboard.zones();
        }
        return new DashboardTemplatePayload(effectiveZones, requiredCapabilities);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DashboardWrapper(List<TemplateZoneSpec> zones) {
    }

    public static DashboardTemplatePayload empty() {
        return new DashboardTemplatePayload(List.of(), null);
    }

    public static DashboardTemplatePayload fromDashboardSpec(DisplayConfigDocument.DashboardSpec spec) {
        if (spec == null || spec.zones() == null) {
            return empty();
        }
        List<TemplateZoneSpec> zones = spec.zones().stream()
                .map(z -> new TemplateZoneSpec(
                        z.id(),
                        z.kind(),
                        z.name(),
                        z.letter(),
                        z.color(),
                        z.cards().stream().map(c -> new TemplateCardSpec(
                                c.id(),
                                c.title(),
                                c.color(),
                                c.primary() == null ? null : new TemplateExprSpec(
                                        c.primary().expr(), c.primary().label(), c.primary().alias(), null),
                                c.secondary().stream()
                                        .map(s -> new TemplateExprSpec(s.expr(), s.label(), s.alias(), null))
                                        .toList(),
                                c.legacyNamingResolved(),
                                null, null, null, null, null, null, null, null, null, null, null))
                                .toList(),
                        z.hidden(),
                        z.nameI18n()))
                .toList();
        return new DashboardTemplatePayload(zones, null);
    }

    public DisplayConfigDocument.DashboardSpec toDashboardSpec() {
        List<DisplayConfigDocument.ZoneSpec> converted = zones.stream()
                .map(z -> new DisplayConfigDocument.ZoneSpec(
                        z.id(),
                        z.kind(),
                        z.name(),
                        z.letter(),
                        z.color(),
                        z.cards().stream().map(c -> new DisplayConfigDocument.CardSpec(
                                c.id(),
                                c.title(),
                                c.color(),
                                c.primary() == null ? null : new DisplayConfigDocument.ExprSpec(
                                        c.primary().expr(), c.primary().label(), c.primary().alias()),
                                c.secondary().stream()
                                        .map(s -> new DisplayConfigDocument.ExprSpec(s.expr(), s.label(), s.alias()))
                                        .toList(),
                                c.legacyNamingResolved()))
                                .toList(),
                        z.hidden(),
                        z.nameI18n()))
                .toList();
        return new DisplayConfigDocument.DashboardSpec(converted);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TemplateZoneSpec(
            String id,
            String kind,
            String name,
            String letter,
            String color,
            List<TemplateCardSpec> cards,
            boolean hidden,
            Map<String, String> nameI18n) {
        public TemplateZoneSpec {
            cards = cards == null ? List.of() : List.copyOf(cards);
            nameI18n = nameI18n == null ? null : copyNullableMap(nameI18n);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TemplateCardSpec(
            String id,
            String title,
            String color,
            TemplateExprSpec primary,
            List<TemplateExprSpec> secondary,
            Boolean legacyNamingResolved,
            Boolean required,
            List<String> requiredCapabilities,
            Map<String, String> businessDimensions,
            String unit,
            String drilldownUrl,
            String systemKey,
            List<String> systemKeys,
            Map<String, Object> filters,
            Boolean hideScope,
            Boolean hideOriginalMetricName,
            Map<String, String> titleI18n) {
        public TemplateCardSpec {
            secondary = secondary == null ? List.of() : List.copyOf(secondary);
            requiredCapabilities = requiredCapabilities == null ? null : List.copyOf(requiredCapabilities);
            businessDimensions = businessDimensions == null ? null : copyNullableMap(businessDimensions);
            systemKeys = systemKeys == null ? null : List.copyOf(systemKeys);
            filters = filters == null ? null : copyNullableObjectMap(filters);
            titleI18n = titleI18n == null ? null : copyNullableMap(titleI18n);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TemplateExprSpec(
            String expr,
            String label,
            Map<String, String> alias,
            String unit) {
        public TemplateExprSpec {
            alias = alias == null ? null : copyNullableMap(alias);
        }
    }

    private static Map<String, String> copyNullableMap(Map<String, String> source) {
        Map<String, String> copy = new LinkedHashMap<>();
        source.forEach((k, v) -> {
            if (k != null && v != null) {
                copy.put(k, v);
            }
        });
        return Map.copyOf(copy);
    }

    private static Map<String, Object> copyNullableObjectMap(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((k, v) -> {
            if (k != null) {
                copy.put(k, v);
            }
        });
        return java.util.Collections.unmodifiableMap(copy);
    }
}
