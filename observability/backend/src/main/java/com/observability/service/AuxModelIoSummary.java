package com.observability.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.observability.ingest.IngestMaskingPolicy;

import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Restricts auxiliary model I/O to small, producer-declared summaries. */
final class AuxModelIoSummary {
    static final String SCHEMA_KEY = "ai.aux.io.schema";
    static final Set<String> DECLARATION_KEYS = Set.of("ai.aux.kind", "ai.span.kind", "span.kind", SCHEMA_KEY);
    private static final String SCHEMA = "summary.v1";
    private static final ObjectReader READER = new ObjectMapper().reader()
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern LONG_DIGITS = Pattern.compile("[0-9]{11,}");

    private AuxModelIoSummary() {}

    static String validate(Map<String, String> attrs, String ioKey, String raw) {
        if (!SCHEMA.equals(attrs.get(SCHEMA_KEY))
                || raw == null || raw.length() > 8192) return null;
        boolean input = "ai.io.prompt".equals(ioKey);
        if (!input && !"ai.io.response".equals(ioKey)) return null;
        String kind = AuxModelSummaryService.resolveAuxKind(attrs);
        if (kind == null) return null;
        Set<String> allowed = switch (kind) {
            case "EMBEDDING" -> input ? Set.of("itemCount", "requestedDimensions") : Set.of("vectorCount", "dimensions");
            case "RECOMMENDATION" -> input ? Set.of("requestedCount", "candidateCount", "candidateIds")
                    : Set.of("selectedCount", "selectedIds");
            default -> Set.of();
        };
        if (allowed.isEmpty()) return null;
        try {
            JsonNode root = READER.readTree(raw);
            if (root == null || !root.isObject() || root.isEmpty()) return null;
            Iterator<Map.Entry<String, JsonNode>> entries = root.fields();
            while (entries.hasNext()) {
                var field = entries.next();
                if (!allowed.contains(field.getKey()) || !valid(field.getKey(), field.getValue())) return null;
            }
            return root.toString();
        } catch (JsonProcessingException invalid) {
            return null;
        }
    }

    private static boolean valid(String key, JsonNode value) {
        if ("candidateIds".equals(key) || "selectedIds".equals(key)) {
            if (!value.isArray() || value.size() > 40) return false;
            for (JsonNode id : value) {
                if (!id.isTextual() && !id.isIntegralNumber()) return false;
                String text = id.asText();
                String lower = text.toLowerCase(Locale.ROOT);
                if (!ID.matcher(text).matches() || LONG_DIGITS.matcher(text).find()
                        || lower.startsWith("sk-") || lower.startsWith("ak-") || lower.startsWith("demo")
                        || IngestMaskingPolicy.wouldMaskText(text)) return false;
            }
            return true;
        }
        if ("dimensions".equals(key)) {
            if (!value.isArray() || value.size() > 16) return false;
            for (JsonNode dim : value) if (!count(dim)) return false;
            return true;
        }
        return count(value);
    }

    private static boolean count(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0
                && value.intValue() <= 1_000_000;
    }
}

