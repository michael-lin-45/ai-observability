package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * One comparison-only semantic canonicalization boundary for metric catalog data.
 * It never rewrites the value stored or shown to an operator.
 */
public final class MetricCatalogSemantics {

    public static final int CURRENT_HASH_VERSION = 2;
    private static final ObjectMapper CANONICAL_MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private MetricCatalogSemantics() { }

    public static MetricCatalogDocument canonicalizeForComparison(MetricCatalogDocument source) {
        if (source == null) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        source.payload().forEach((field, value) ->
                payload.put(field, canonicalizeValue(field, value)));
        return new MetricCatalogDocument(
                source.metricId(), source.dimension(), source.subDimension(), source.dataSource(),
                source.implementationMethod(), source.collection(), source.businessPriority(),
                source.implementationPriority(), source.implementationStatus(), source.displayName(),
                payload);
    }

    public static Object canonicalizeValue(String field, Object value) {
        if (value == null) {
            return null;
        }
        if ("allowedTags".equals(field) || "legacyCanonicalNames".equals(field)) {
            if (value instanceof Collection<?> collection) {
                List<String> values = collection.stream()
                        .map(String::valueOf)
                        .sorted()
                        .toList();
                return values;
            }
            return value;
        }
        if ("fixedTags".equals(field) && value instanceof Map<?, ?> map) {
            return sortedMap(map);
        }
        return value;
    }

    public static String canonicalIdentity(MetricCatalogDocument source) {
        MetricCatalogDocument canonical = canonicalizeForComparison(source);
        Map<String, Object> identity = new TreeMap<>();
        identity.put("canonicalName", canonical.payload().get("canonicalName"));
        identity.put("fixedTags", canonical.payload().get("fixedTags"));
        try {
            return CANONICAL_MAPPER.writeValueAsString(identity);
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to canonicalize metric identity", exception);
        }
    }

    public static String canonicalJson(List<MetricCatalogDocument> documents) {
        List<MetricCatalogDocument> ordered = documents == null
                ? List.of()
                : documents.stream()
                        .map(MetricCatalogSemantics::canonicalizeForComparison)
                        .sorted(Comparator.comparing(MetricCatalogDocument::metricId,
                                Comparator.nullsFirst(String::compareTo)))
                        .toList();
        try {
            return CANONICAL_MAPPER.writeValueAsString(ordered);
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to serialize metric catalog semantics", exception);
        }
    }

    private static Map<String, Object> sortedMap(Map<?, ?> source) {
        Map<String, Object> result = new TreeMap<>();
        source.forEach((key, value) -> result.put(String.valueOf(key), sortNested(value)));
        return result;
    }

    private static Object sortNested(Object value) {
        if (value instanceof Map<?, ?> map) {
            return sortedMap(map);
        }
        if (value instanceof List<?> list) {
            return new ArrayList<>(list);
        }
        return value;
    }
}
