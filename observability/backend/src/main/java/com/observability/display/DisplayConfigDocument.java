package com.observability.display;

import java.util.List;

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
            List<CardSpec> cards) {
        public ZoneSpec {
            cards = cards == null ? List.of() : List.copyOf(cards);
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

    public record MonitorSpec(List<String> hiddenMetricIds) {
        public MonitorSpec {
            hiddenMetricIds = hiddenMetricIds == null ? List.of() : List.copyOf(hiddenMetricIds);
        }
    }
}
