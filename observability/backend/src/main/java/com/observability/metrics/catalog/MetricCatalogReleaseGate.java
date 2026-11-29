package com.observability.metrics.catalog;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Classifies changes that cannot be applied to the backend alone because the root
 * application still receives the metric contract from its deployed YAML.
 */
@Component
public class MetricCatalogReleaseGate {

    public static final String READY = "READY";
    public static final String REQUIRES_DEPLOYMENT = "REQUIRES_DEPLOYMENT";
    private static final List<String> TECHNICAL_FIELDS = List.of(
            "metricId", "canonicalMetricId", "canonicalName", "instrument", "semanticType",
            "instrumentDescription", "unit", "bucketsMs", "percentiles", "allowedTags",
            "fixedTags", "status", "legacyCanonicalNames");

    public ReleaseCheck check(
            List<MetricCatalogDocument> active,
            List<MetricCatalogDocument> draft) {
        return check(active, draft, List.of());
    }

    public ReleaseCheck check(
            List<MetricCatalogDocument> active,
            List<MetricCatalogDocument> draft,
            List<MetricCatalogDocument> shippedBaseline) {
        List<TechnicalChange> changes = technicalChanges(active, draft);
        if (changes.isEmpty()) {
            return new ReleaseCheck(READY, TECHNICAL_FIELDS, changes,
                    "当前草稿没有运行时技术契约变更，可在线发布");
        }
        Map<String, MetricCatalogDocument> draftById = index(draft);
        Map<String, MetricCatalogDocument> shippedById = index(shippedBaseline);
        boolean matchesShipped = changes.stream()
                .map(TechnicalChange::metricId)
                .distinct()
                .allMatch(id -> matchesShippedContract(draftById.get(id), shippedById.get(id)));
        if (matchesShipped) {
            return new ReleaseCheck(READY, TECHNICAL_FIELDS, changes,
                    "变更指标的技术契约与当前部署包内的 YAML 基线一致，可发布");
        }
        String message = "发现运行时技术契约变更，需先生成并部署 YAML 后再发布："
                + changes.stream().limit(8)
                        .map(change -> change.metricId() + "." + change.field())
                        .reduce((left, right) -> left + ", " + right)
                        .orElse("unknown");
        return new ReleaseCheck(REQUIRES_DEPLOYMENT, TECHNICAL_FIELDS, changes, message);
    }

    private static boolean matchesShippedContract(
            MetricCatalogDocument draft,
            MetricCatalogDocument shipped) {
        // Missing rows carry no shipped contract. A deletion must not be inferred from absence.
        return draft != null && shipped != null && TECHNICAL_FIELDS.stream()
                .allMatch(field -> Objects.deepEquals(canonicalValue(draft, field), canonicalValue(shipped, field)));
    }

    public static List<TechnicalChange> technicalChanges(
            List<MetricCatalogDocument> active,
            List<MetricCatalogDocument> draft) {
        Map<String, MetricCatalogDocument> before = index(active);
        Map<String, MetricCatalogDocument> after = index(draft);
        Set<String> ids = new TreeSet<>();
        ids.addAll(before.keySet());
        ids.addAll(after.keySet());
        List<TechnicalChange> changes = new ArrayList<>();
        for (String metricId : ids) {
            MetricCatalogDocument previous = before.get(metricId);
            MetricCatalogDocument next = after.get(metricId);
            if (previous == null || next == null) {
                changes.add(new TechnicalChange(
                        metricId, "metricId", summarize(previous == null ? null : previous.metricId()),
                        summarize(next == null ? null : next.metricId())));
                continue;
            }
            for (String field : TECHNICAL_FIELDS) {
                Object left = canonicalValue(previous, field);
                Object right = canonicalValue(next, field);
                if (!Objects.deepEquals(left, right)) {
                    changes.add(new TechnicalChange(metricId, field, summarize(left), summarize(right)));
                }
            }
        }
        changes.sort(Comparator.comparing(TechnicalChange::metricId)
                .thenComparing(TechnicalChange::field));
        return List.copyOf(changes);
    }

    public void requireReady(ReleaseCheck check) {
        if (check != null && !READY.equals(check.status())) {
            throw new TechnicalContractChangeException(check);
        }
    }

    public static List<String> technicalFields() {
        return TECHNICAL_FIELDS;
    }

    private static Object canonicalValue(MetricCatalogDocument document, String field) {
        return "metricId".equals(field)
                ? document.metricId()
                : MetricCatalogSemantics.canonicalizeValue(field, document.payload().get(field));
    }

    private static Object value(MetricCatalogDocument document, String field) {
        if ("metricId".equals(field)) {
            return document.metricId();
        }
        return document.payload().get(field);
    }

    private static Map<String, MetricCatalogDocument> index(List<MetricCatalogDocument> rows) {
        Map<String, MetricCatalogDocument> result = new LinkedHashMap<>();
        if (rows != null) {
            rows.forEach(row -> result.put(row.metricId(), row));
        }
        return result;
    }

    private static String summarize(Object value) {
        if (value == null) {
            return "<missing>";
        }
        return String.valueOf(value);
    }

    public record TechnicalChange(
            String metricId,
            String field,
            String before,
            String after) { }

    public record ReleaseCheck(
            String status,
            List<String> technicalFields,
            List<TechnicalChange> changes,
            String message,
            String baselineContentStatus,
            String baselineTechnicalStatus,
            List<TechnicalChange> baselineDrift,
            int contentDriftRawCount,
            int contentDriftCount,
            Map<String, Integer> contentDriftByNature,
            List<MetricCatalogContentDiff.ContentChange> contentDriftTopN) {

        public ReleaseCheck(
                String status,
                List<String> technicalFields,
                List<TechnicalChange> changes,
                String message) {
            this(status, technicalFields, changes, message, null, null, List.of(),
                    0, 0, Map.of(), List.of());
        }

        /** 保留旧 7 参构造器（D-1 修复引入，前端契约与既有测试依赖）。 */
        public ReleaseCheck(
                String status,
                List<String> technicalFields,
                List<TechnicalChange> changes,
                String message,
                String baselineContentStatus,
                String baselineTechnicalStatus,
                List<TechnicalChange> baselineDrift) {
            this(status, technicalFields, changes, message, baselineContentStatus,
                    baselineTechnicalStatus, baselineDrift, 0, 0, Map.of(), List.of());
        }

        public ReleaseCheck {
            technicalFields = List.copyOf(technicalFields);
            changes = List.copyOf(changes);
            baselineDrift = baselineDrift == null ? List.of() : List.copyOf(baselineDrift);
            contentDriftByNature = contentDriftByNature == null
                    ? Map.of()
                    : java.util.Collections.unmodifiableMap(
                            new LinkedHashMap<>(contentDriftByNature));
            contentDriftTopN = contentDriftTopN == null ? List.of() : List.copyOf(contentDriftTopN);
        }

        public boolean ready() {
            return READY.equals(status);
        }

        public int baselineDriftCount() {
            return baselineDrift.size();
        }

        public ReleaseCheck withBaseline(MetricCatalogStore.CatalogBaselineStatus baseline) {
            if (baseline == null) {
                return this;
            }
            return new ReleaseCheck(
                    status, technicalFields, changes, message,
                    baseline.baselineContentStatus(), baseline.baselineTechnicalStatus(),
                    baseline.baselineDrift(),
                    baseline.contentDriftRawCount(), baseline.contentDriftCount(),
                    baseline.contentDriftByNature(), baseline.contentDriftTopN());
        }
    }
}
