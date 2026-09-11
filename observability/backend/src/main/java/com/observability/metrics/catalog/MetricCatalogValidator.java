package com.observability.metrics.catalog;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class MetricCatalogValidator {

    private static final Pattern METRIC_ID = Pattern.compile("^[A-Z]{3}-\\d{3}$");
    private static final Set<String> STATUSES = Set.of(
            "AVAILABLE", "PROXY", "ALIAS", "WAITING_SOURCE",
            "WAITING_EVALUATION", "WAITING_EXTERNAL");
    private static final Set<String> BUSINESS_PRIORITIES = Set.of("HIGH", "MEDIUM", "LOW");
    private static final Set<String> IMPLEMENTATION_PRIORITIES = Set.of("STANDARD", "LOW");

    public CatalogValidationReport validate(List<MetricCatalogDocument> rows) {
        List<CatalogValidationIssue> errors = new ArrayList<>();
        List<CatalogValidationIssue> warnings = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Map<String, String> identities = new HashMap<>();
        Map<String, List<String>> dependencies = new HashMap<>();
        for (MetricCatalogDocument row : rows) {
            validateRow(row, errors, warnings);
            if (!ids.add(row.metricId())) {
                error(errors, "DUPLICATE_METRIC_ID", row.metricId(), "metricId", "duplicate metricId");
            }
            String identity = text(row.payload(), "canonicalName") + "|" + row.payload().get("fixedTags");
            String previous = identities.putIfAbsent(identity, row.metricId());
            if (previous != null && !identity.startsWith("|")) {
                error(errors, "AMBIGUOUS_CANONICAL_IDENTITY", row.metricId(), "canonicalName",
                        "canonicalName + fixedTags duplicates " + previous);
            }
            dependencies.put(row.metricId(), stringList(row.payload().get("derivedSourceIds")));
        }
        detectCycles(dependencies, errors);
        return new CatalogValidationReport(errors, warnings);
    }

    private void validateRow(
            MetricCatalogDocument row,
            List<CatalogValidationIssue> errors,
            List<CatalogValidationIssue> warnings) {
        if (row.metricId() == null || !METRIC_ID.matcher(row.metricId()).matches()) {
            error(errors, "INVALID_METRIC_ID", row.metricId(), "metricId", "metricId must match ^[A-Z]{3}-\\d{3}$");
        }
        required(errors, row.metricId(), "displayName", row.displayName());
        required(errors, row.metricId(), "dimension", row.dimension());
        enumValue(errors, row.metricId(), "implementationStatus", row.implementationStatus(), STATUSES);
        enumValue(errors, row.metricId(), "businessPriority", row.businessPriority(), BUSINESS_PRIORITIES);
        enumValue(errors, row.metricId(), "implementationPriority", row.implementationPriority(), IMPLEMENTATION_PRIORITIES);

        if (Set.of("AVAILABLE", "PROXY", "ALIAS").contains(row.implementationStatus())) {
            for (String field : List.of("producerRef", "queryRef", "testRef")) {
                if (text(row.payload(), field).isBlank()) {
                    error(errors, "AVAILABLE_EVIDENCE_REQUIRED", row.metricId(), field,
                            row.implementationStatus() + " requires " + field);
                }
            }
            String dependency = text(row.payload(), "dependencyOwner") + " "
                    + text(row.payload(), "missingContract");
            if (isUnconnectedExternal(dependency)) {
                error(errors, "EXTERNAL_DEPENDENCY_NOT_CONNECTED", row.metricId(),
                        "implementationStatus", "external evaluation or guardrail dependency is not connected");
            }
        } else if (text(row.payload(), "missingContract").isBlank()) {
            warnings.add(new CatalogValidationIssue(
                    "WAITING_CONTRACT_MISSING", row.metricId(), "missingContract",
                    "waiting metric should describe its missing contract"));
        }
    }

    private static boolean isUnconnectedExternal(String value) {
        return value.contains("外部测评") || value.contains("安全围栏系统未接入")
                || value.toLowerCase().contains("external evaluation")
                || value.toLowerCase().contains("guardrail not connected");
    }

    private static void detectCycles(
            Map<String, List<String>> graph,
            List<CatalogValidationIssue> errors) {
        Set<String> visited = new HashSet<>();
        Set<String> active = new HashSet<>();
        for (String id : graph.keySet()) {
            visit(id, graph, visited, active, errors);
        }
    }

    private static void visit(
            String id,
            Map<String, List<String>> graph,
            Set<String> visited,
            Set<String> active,
            List<CatalogValidationIssue> errors) {
        if (active.contains(id)) {
            error(errors, "DERIVED_DEPENDENCY_CYCLE", id, "derivedSourceIds",
                    "derived metric dependency cycle detected");
            return;
        }
        if (!visited.add(id)) {
            return;
        }
        active.add(id);
        for (String dependency : graph.getOrDefault(id, List.of())) {
            if (graph.containsKey(dependency)) {
                visit(dependency, graph, visited, active, errors);
            }
        }
        active.remove(id);
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(String::valueOf).toList();
    }

    private static void required(
            List<CatalogValidationIssue> errors, String id, String field, String value) {
        if (value == null || value.isBlank()) {
            error(errors, "REQUIRED_FIELD", id, field, field + " is required");
        }
    }

    private static void enumValue(
            List<CatalogValidationIssue> errors,
            String id,
            String field,
            String value,
            Set<String> allowed) {
        if (value == null || !allowed.contains(value)) {
            error(errors, "INVALID_ENUM", id, field, field + " has an unsupported value");
        }
    }

    private static String text(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static void error(
            List<CatalogValidationIssue> errors,
            String code,
            String id,
            String field,
            String message) {
        errors.add(new CatalogValidationIssue(code, id, field, message));
    }

    public record CatalogValidationIssue(String code, String metricId, String field, String message) { }

    public record CatalogValidationReport(
            List<CatalogValidationIssue> errors,
            List<CatalogValidationIssue> warnings) {
        public CatalogValidationReport {
            errors = List.copyOf(errors);
            warnings = List.copyOf(warnings);
        }

        static CatalogValidationReport single(String message) {
            return new CatalogValidationReport(
                    List.of(new CatalogValidationIssue("CATALOG_VALIDATION", null, null, message)),
                    List.of());
        }

        public boolean valid() {
            return errors.isEmpty();
        }
    }
}
