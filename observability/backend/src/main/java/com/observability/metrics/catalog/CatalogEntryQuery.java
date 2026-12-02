package com.observability.metrics.catalog;

import java.util.List;
import java.util.Locale;

public record CatalogEntryQuery(
        List<String> dimension,
        List<String> subDimension,
        List<String> dataSource,
        List<String> implementationMethod,
        List<String> businessPriority,
        List<String> implementationPriority,
        List<String> implementationStatus,
        String q,
        int page,
        int size) {

    public CatalogEntryQuery {
        dimension = selected(dimension);
        subDimension = selected(subDimension);
        dataSource = selected(dataSource);
        implementationMethod = selected(implementationMethod);
        businessPriority = selected(businessPriority);
        implementationPriority = selected(implementationPriority);
        implementationStatus = selected(implementationStatus);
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

    public boolean isUnfiltered() {
        return dimension.isEmpty() && subDimension.isEmpty() && dataSource.isEmpty()
                && implementationMethod.isEmpty() && businessPriority.isEmpty() && implementationPriority.isEmpty()
                && implementationStatus.isEmpty() && blank(q);
    }

    private static List<String> selected(List<String> values) {
        return values == null ? List.of() : values.stream().filter(value -> !blank(value)).distinct().toList();
    }

    private static String searchable(MetricCatalogDocument row) {
        return String.join(" ", safe(row.metricId()), safe(row.displayName()),
                safe(row.dimension()), safe(row.subDimension()), safe(row.dataSource()),
                safe(row.implementationMethod()), safe(row.collection())).toLowerCase(Locale.ROOT);
    }

    private static boolean equalsIfSet(List<String> filters, String value) {
        return filters.isEmpty() || filters.stream().anyMatch(filter -> filter.equalsIgnoreCase(safe(value)));
    }

    private static boolean containsIfSet(List<String> filters, String value) {
        String text = safe(value).toLowerCase(Locale.ROOT);
        return filters.isEmpty() || filters.stream().anyMatch(filter -> text.contains(filter.toLowerCase(Locale.ROOT)));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank() || "all".equalsIgnoreCase(value);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
