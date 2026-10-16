package com.observability.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Shared fail-closed rules for graph identity fields; never retains an unmasked copy. */
public final class GraphIdentitySafety {
    public static final String MARKER_KEY = "obs.graph.identity.redaction";
    public static final String SENSITIVE_ID_REDACTED = "SENSITIVE_ID_REDACTED";

    private static final Set<String> IDENTITY_ATTRIBUTES = Set.of(
            "graph.id", "graph.run.id", "graph.node.id", "graph.execution.id",
            "graph.run.execution.id", "graph.node.execution.id");
    private static final Pattern MASKED_PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d\\*{4}\\d{4}(?!\\d)");
    private static final Pattern MASKED_NATIONAL_ID =
            Pattern.compile("(?<![0-9Xx])\\d{3}\\*{11}\\d{3}[\\dXx](?![0-9Xx])");
    private static final Pattern MASKED_BANK_CARD =
            Pattern.compile("(?<!\\d)[3-6]\\d{3} \\*{4} \\*{4} \\d{4}(?!\\d)");
    private static final IngestMaskingPolicy MASKING_POLICY = new IngestMaskingPolicy();

    private GraphIdentitySafety() {}

    /** Mask-shaped values are treated as ambiguous legacy output, not as safe literal IDs. */
    public static boolean isUnsafeIdentifier(String value) {
        if (value == null || value.isBlank()) return false;
        return IngestMaskingPolicy.wouldMaskText(value)
                || value.contains("[REDACTED_KEY]")
                || MASKED_PHONE.matcher(value).find()
                || MASKED_NATIONAL_ID.matcher(value).find()
                || MASKED_BANK_CARD.matcher(value).find();
    }

    public static boolean hasUnsafeDefinition(JsonNode definition) {
        if (definition == null || !definition.isObject()) return false;
        if (isUnsafeIdentifier(text(definition.get("graphId")))) return true;
        JsonNode nodes = definition.get("nodes");
        if (nodes != null && nodes.isArray()) {
            for (JsonNode node : nodes) {
                if (isUnsafeIdentifier(text(node.get("id")))) return true;
            }
        }
        JsonNode edges = definition.get("edges");
        if (edges != null && edges.isArray()) {
            for (JsonNode edge : edges) {
                if (isUnsafeIdentifier(text(edge.get("from"))) || isUnsafeIdentifier(text(edge.get("to")))) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean hasUnsafeDefinition(String raw, ObjectMapper objectMapper) {
        if (raw == null || raw.isBlank()) return false;
        try {
            return hasUnsafeDefinition(objectMapper.readTree(raw));
        } catch (Exception ignored) {
            // Malformed definition content still passes through the existing text masker.
            return IngestMaskingPolicy.wouldMaskText(raw) || raw.contains("[REDACTED_KEY]");
        }
    }

    public static boolean isUnsafeIdentityAttribute(String key, String value, ObjectMapper objectMapper) {
        if (IDENTITY_ATTRIBUTES.contains(key)) return isUnsafeIdentifier(value);
        return "graph.definition".equals(key) && hasUnsafeDefinition(value, objectMapper);
    }

    public static boolean hasUnsafeSpanIdentity(Map<String, String> attributes, ObjectMapper objectMapper) {
        if (attributes == null || attributes.isEmpty()) return false;
        if (SENSITIVE_ID_REDACTED.equals(attributes.get(MARKER_KEY))) return true;
        return attributes.entrySet().stream()
                .anyMatch(entry -> isUnsafeIdentityAttribute(entry.getKey(), entry.getValue(), objectMapper));
    }

    /** Safe view projection for legacy rows; identity values are always masked independent of UI settings. */
    public static Map<String, String> safeAttributeProjection(Map<String, String> raw, ObjectMapper objectMapper) {
        if (raw == null || raw.isEmpty()) return raw;
        boolean unsafe = hasUnsafeSpanIdentity(raw, objectMapper);
        Map<String, String> safe = new LinkedHashMap<>(raw);
        safe.remove(MARKER_KEY); // A client cannot supply the internal marker as trusted provenance.
        for (String key : IDENTITY_ATTRIBUTES) {
            String value = safe.get(key);
            if (value != null) safe.put(key, MASKING_POLICY.maskText(value));
        }
        String definition = safe.get("graph.definition");
        if (definition != null) safe.put("graph.definition", MASKING_POLICY.maskText(definition));
        if (unsafe) safe.put(MARKER_KEY, SENSITIVE_ID_REDACTED);
        return safe;
    }

    private static String text(JsonNode node) {
        return node == null || !node.isValueNode() ? null : node.asText();
    }
}
