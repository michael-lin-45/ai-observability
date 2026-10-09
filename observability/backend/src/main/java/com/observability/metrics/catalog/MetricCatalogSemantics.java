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
import java.util.Set;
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

    /**
     * 设计 75 §5.2：仅供**诊断比较**的空值哨兵集合。DB 侧的
     * {@code BackendMetricCatalog.bindableEntryPayload()} 会把空白枚举字段写成这些哨兵，
     * 而 YAML 侧保留空串 ⇒ 两侧会被记为不同值。诊断比较时统一归为同一「空」类。
     *
     * <p><b>该集合不参与</b> {@link #canonicalizeValue} / {@link #canonicalJson} /
     * {@code contentSha256} 的既有行为——后者的算法与 {@code contentHashVersion=2}
     * 必须保持不变（见设计 75 §5.1）。
     */
    private static final Set<String> DIAGNOSTIC_NULL_SENTINELS = Set.of("NONE", "UNSET", "N/A");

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

    /**
     * 设计 75 §5.2：把空串、null 与哨兵（{@code NONE}/{@code UNSET}/{@code N/A}）
     * 统一归为同一「空」类，用于**诊断比较**。其余字段复用
     * {@link #canonicalizeValue} 的集合/Map 排序规则。
     *
     * <p>只读：不改变任何被存储或展示的值，也不参与 {@code contentSha256} 的计算。
     */
    public static Object canonicalizeForDiagnosis(String field, Object value) {
        if (isNullSentinel(value)) {
            return null;
        }
        return canonicalizeValue(field, value);
    }

    /** 值为 null、空白或被写入哨兵（{@code NONE}/{@code UNSET}/{@code N/A}）时为真。 */
    public static boolean isNullSentinel(Object value) {
        if (value == null) {
            return true;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() || DIAGNOSTIC_NULL_SENTINELS.contains(text);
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
