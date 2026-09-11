package com.observability.metrics.catalog;

import java.util.Locale;

public record CatalogEntryQuery(
        String dimension,
        String subDimension,
        String dataSource,
        String implementationMethod,
        String businessPriority,
        String implementationPriority,
        String implementationStatus,
        String q,
        int page,
        int size) {

    public CatalogEntryQuery {
        page = Math.max(0, page);
        size = size <= 0 ? 20 : Math.min(size, 200);
    }

    public static CatalogEntryQuery all() {
        return new CatalogEntryQuery(null, null, null, null, null, null, null, null, 0, 200);
    }

    public boolean matches(MetricCatalogDocument row) {
        return equalsIfSet(dimension, row.dimension())
                && equalsIfSet(subDimension, row.subDimension())
                && containsIfSet(dataSource, row.dataSource())
                && containsIfSet(implementationMethod, row.implementationMethod())
                && equalsIfSet(businessPriority, row.businessPriority())
                && equalsIfSet(implementationPriority, row.implementationPriority())
                && equalsIfSet(implementationStatus, row.implementationStatus())
                && (blank(q) || searchable(row).contains(q.toLowerCase(Locale.ROOT)));
    }

    private static String searchable(MetricCatalogDocument row) {
        return String.join(" ", safe(row.metricId()), safe(row.displayName()),
                safe(row.dimension()), safe(row.subDimension()), safe(row.dataSource()),
                safe(row.implementationMethod()), safe(row.collection())).toLowerCase(Locale.ROOT);
    }

    private static boolean equalsIfSet(String filter, String value) {
        return blank(filter) || filter.equalsIgnoreCase(safe(value));
    }

    private static boolean containsIfSet(String filter, String value) {
        return blank(filter) || safe(value).toLowerCase(Locale.ROOT)
                .contains(filter.toLowerCase(Locale.ROOT));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank() || "all".equalsIgnoreCase(value);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
