package com.observability.ingest;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.observability.metrics.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.util.*;

/** Trusted startup declarations, not telemetry, authorization grants, or inferred framework types. */
@Component
public final class SourceCapabilityRegistry {
    public static final List<String> FEATURES = List.of("metrics", "logs", "sessions", "traces", "topology", "insights");
    private static final Set<String> STATES = Set.of("AVAILABLE", "WAITING_SOURCE", "NOT_IMPLEMENTED");
    private static final Set<String> REASONS = Set.of("SOURCE_DECLARED", "UPSTREAM_SIGNAL_ABSENT", "CHANNEL_NOT_BUILT", "QUERY_NOT_CONNECTED", "DEFINITION_NOT_PUBLISHED");
    private final Map<String, Map<String, Map<String, String>>> declarations;

    public SourceCapabilityRegistry(@Value("${observability.source-capabilities:{}}") String json, ObjectMapper mapper) {
        try {
            if (json == null || json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65_536) throw invalid();
            JsonNode root = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(json);
            if (root == null || !root.isObject() || root.size() > 256) throw invalid();
            Map<String, Map<String, Map<String, String>>> systems = new LinkedHashMap<>();
            var entries = root.fields();
            while (entries.hasNext()) {
                var system = entries.next();
                if (!SystemIdentifiers.system(system.getKey())
                        || !system.getValue().isObject() || system.getValue().size() > FEATURES.size()) throw invalid();
                Map<String, Map<String, String>> features = new LinkedHashMap<>();
                var rows = system.getValue().fields();
                while (rows.hasNext()) {
                    var row = rows.next();
                    JsonNode value = row.getValue();
                    if (!FEATURES.contains(row.getKey()) || !value.isObject() || value.size() != 2
                            || !value.path("status").isTextual() || !value.path("reason").isTextual()) throw invalid();
                    String status = value.path("status").asText(), reason = value.path("reason").asText();
                    if (!STATES.contains(status) || !REASONS.contains(reason)
                            || "AVAILABLE".equals(status) != "SOURCE_DECLARED".equals(reason)) throw invalid();
                    features.put(row.getKey(), Map.of("status", status, "reason", reason));
                }
                systems.put(system.getKey(), Map.copyOf(features));
            }
            declarations = Map.copyOf(systems);
        } catch (Exception malformed) {
            // Do not retain/echo raw config or parser messages which may contain credentials.
            throw invalid();
        }
    }

    public Map<String, Object> snapshot(List<String> authorizedSystems) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String system : authorizedSystems) {
            Map<String, Object> features = new LinkedHashMap<>();
            for (String feature : FEATURES) features.put(feature, capability(system, feature));
            rows.add(Map.of("system_key", system, "features", features));
        }
        return Map.of("rows", rows, "applied_systems", List.copyOf(authorizedSystems));
    }

    public MetricQueryResult applyMetricAbsence(MetricQuery query, MetricQueryResult result) {
        if (result == null || !query.hasResolvedSystemScope()) return result;
        List<String> systems = query.readableSystemKeys(); // explicit unauthorized key must still fail closed
        if (systems.isEmpty()) return result;
        boolean populated = !result.points().isEmpty();
        if (populated && systems.size() == 1) return result;
        Map<String, MetricDataStatus> states = new LinkedHashMap<>(result.sourceStates());
        SortedSet<String> reasons = new TreeSet<>();
        for (String system : systems) {
            MetricDataStatus existing = states.getOrDefault(system, result.status());
            states.putIfAbsent(system, existing);
            if (existing != MetricDataStatus.NO_DATA) continue;
            Map<String, String> capability = capability(system, "metrics");
            String status = capability.get("status");
            if ("WAITING_SOURCE".equals(status) || "NOT_IMPLEMENTED".equals(status)) {
                states.put(system, MetricDataStatus.valueOf(status)); reasons.add(capability.get("reason"));
            }
        }
        if (reasons.isEmpty()) return result;
        // A system with valid values keeps the merged state FRESH; the declared gap stays in source_states.
        MetricDataStatus overall = ScopedMetricQueryResults.overall(states,
                ScopedMetricQueryResults.reportingSystems(result.points()));
        return new MetricQueryResult(result.metricId(), result.canonicalName(), result.window(), result.points(), overall,
                result.sourceUpdatedAt(), result.freshnessSeconds(), result.source() + ":source-capability:" + String.join(",", reasons),
                result.thresholdStatus(), states);
    }

    /** Read-side absence only: never grants scope and never overrides a real observation. */
    public Map<String, String> fieldAbsence(String system, String feature) {
        Map<String, String> capability = system == null ? Map.of() : capability(system, feature);
        if ("NOT_IMPLEMENTED".equals(capability.get("status")) || "WAITING_SOURCE".equals(capability.get("status"))) return capability;
        return Map.of("status", "NOT_RECEIVED", "reason", "SAMPLE_NOT_RECEIVED");
    }

    private Map<String, String> capability(String system, String feature) {
        return declarations.getOrDefault(system, Map.of()).getOrDefault(feature, Map.of("status", "UNKNOWN", "reason", "UNDECLARED"));
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("SOURCE_CAPABILITY_CONFIG_INVALID"); }
}
