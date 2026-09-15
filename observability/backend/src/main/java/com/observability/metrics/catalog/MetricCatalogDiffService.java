package com.observability.metrics.catalog;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class MetricCatalogDiffService {

    public CatalogDiff diff(
            List<MetricCatalogDocument> before,
            List<MetricCatalogDocument> after) {
        Map<String, MetricCatalogDocument> previous = index(before);
        Map<String, MetricCatalogDocument> next = index(after);
        long added = next.keySet().stream().filter(id -> !previous.containsKey(id)).count();
        long removed = previous.keySet().stream().filter(id -> !next.containsKey(id)).count();
        long changed = next.entrySet().stream()
                .filter(entry -> previous.containsKey(entry.getKey()))
                .filter(entry -> !MetricCatalogSemantics.canonicalizeForComparison(entry.getValue())
                        .equals(MetricCatalogSemantics.canonicalizeForComparison(previous.get(entry.getKey()))))
                .count();
        return new CatalogDiff(added, removed, changed);
    }

    private static Map<String, MetricCatalogDocument> index(List<MetricCatalogDocument> rows) {
        Map<String, MetricCatalogDocument> result = new LinkedHashMap<>();
        rows.forEach(row -> result.put(row.metricId(), row));
        return result;
    }

    public record CatalogDiff(long added, long removed, long changed) { }
}
