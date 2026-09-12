package com.observability.display;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record DisplayConfigDocument(
        int schemaVersion,
        int version,
        DashboardSpec dashboard,
        MonitorSpec monitor) {

    public DisplayConfigDocument {
        dashboard = dashboard == null ? new DashboardSpec(List.of()) : dashboard;
        monitor = monitor == null ? new MonitorSpec(List.of()) : monitor;
    }

    public record DashboardSpec(List<ZoneSpec> zones) {
        public DashboardSpec {
            zones = zones == null ? List.of() : List.copyOf(zones);
        }
    }

    public record ZoneSpec(
            String id,
            String kind,
            String name,
            String letter,
            String color,
            List<CardSpec> cards,
            boolean hidden) {
        public ZoneSpec {
            cards = cards == null ? List.of() : List.copyOf(cards);
        }

        public ZoneSpec(
                String id,
                String kind,
                String name,
                String letter,
                String color,
                List<CardSpec> cards) {
            this(id, kind, name, letter, color, cards, false);
        }

        public ZoneSpec withHidden(boolean hidden) {
            return new ZoneSpec(id, kind, name, letter, color, cards, hidden);
        }

        public ZoneSpec withCards(List<CardSpec> cards) {
            return new ZoneSpec(id, kind, name, letter, color, cards, hidden);
        }
    }

    public record CardSpec(
            String id,
            String title,
            String color,
            ExprSpec primary,
            List<ExprSpec> secondary) {
        public CardSpec {
            secondary = secondary == null ? List.of() : List.copyOf(secondary);
        }
    }

    public record ExprSpec(String expr, String label) {}

    public record MonitorSpec(
            List<String> hiddenMetricIds,
            Map<String, List<String>> moduleOrderByDimension,
            Map<String, List<String>> metricOrderByModule) {
        public MonitorSpec {
            hiddenMetricIds = hiddenMetricIds == null ? List.of() : List.copyOf(hiddenMetricIds);
            moduleOrderByDimension = immutableOrderMap(moduleOrderByDimension);
            metricOrderByModule = immutableOrderMap(metricOrderByModule);
        }

        public MonitorSpec(List<String> hiddenMetricIds) {
            this(hiddenMetricIds, Map.of(), Map.of());
        }
    }

    private static Map<String, List<String>> immutableOrderMap(Map<String, List<String>> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> copy = new LinkedHashMap<>();
        source.forEach((key, values) -> copy.put(
                key,
                values == null ? List.of() : List.copyOf(values)));
        return Map.copyOf(copy);
    }
}
