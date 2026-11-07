package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;

/** Server-owned storage envelope; excluded from public labels and catalog dimensions. */
final class MetricRangeSourceMetadata {
    static final String KEY = "__obs_range_source_v1";
    private static final ObjectMapper JSON = new ObjectMapper();
    record Proof(String unit, boolean sourceStartVerified) { }
    private MetricRangeSourceMetadata() { }
    static Map<String,String> attach(Map<String,String> tags, String unit, Boolean verifiedStart) {
        Map<String,String> stored = new LinkedHashMap<>(tags);
        stored.remove(KEY); // Never trust a public label as the envelope.
        if (unit != null) {
            try { stored.put(KEY, JSON.writeValueAsString(Map.of("schemaVersion",1,"unit",unit,
                    "sourceStartVerified",Boolean.TRUE.equals(verifiedStart)))); }
            catch (Exception e) { throw new IllegalStateException("Range source metadata serialization failed",e); }
        }
        return stored;
    }
    static Proof read(String tagsJson) {
        try {
            var tags = JSON.readTree(tagsJson);var stored = tags.get(KEY);
            if (stored == null || !stored.isTextual()) return null;
            for (var value : tags) if (!value.isTextual()) return null;
            var metadata = JSON.readTree(stored.textValue());
            if (!metadata.isObject() || metadata.size()!=3 || !metadata.path("schemaVersion").isIntegralNumber()
                    || metadata.path("schemaVersion").asInt()!=1 || !metadata.path("unit").isTextual()
                    || !metadata.path("sourceStartVerified").isBoolean()) return null;
            return new Proof(metadata.path("unit").textValue(),metadata.path("sourceStartVerified").booleanValue());
        } catch (Exception invalidMetadata) { return null; }
    }
    static Map<String,String> publicTags(String tagsJson) {
        try {
            Map<String,String> tags = new LinkedHashMap<>();
            JSON.readTree(tagsJson).fields().forEachRemaining(e -> {
                if (!KEY.equals(e.getKey())) tags.put(e.getKey(),e.getValue().textValue());
            });
            return Map.copyOf(tags);
        } catch (Exception invalidTags) { throw new IllegalArgumentException("Invalid range source labels",invalidTags); }
    }
}
