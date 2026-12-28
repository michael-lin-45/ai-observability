package com.observability.metrics;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.IngestMaskingPolicy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Serializes OTLP attributes as deterministic, valid JSON within a strict UTF-8 budget. */
public final class BoundedJsonAttributes {

    static final int MAX_UTF8_BYTES = 8192;
    static final int MAX_VALUE_CODE_POINTS = 512;
    static final int MAX_KEY_CODE_POINTS = 128;
    static final int MAX_ATTRIBUTE_COUNT = 256;
    static final String TRUNCATED_KEY = "__truncated__";

    private final ObjectMapper objectMapper;
    private final IngestMaskingPolicy masking = new IngestMaskingPolicy();

    public BoundedJsonAttributes(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public String serialize(List<OtlpMetricPayload.Attribute> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return "{}";
        }

        Map<String, Object> normalized = new TreeMap<>();
        boolean truncated = false;
        int inspected = 0;
        for (OtlpMetricPayload.Attribute attribute : attributes) {
            if (inspected++ >= MAX_ATTRIBUTE_COUNT) {
                truncated = true;
                break;
            }
            if (attribute == null || attribute.getKey() == null || attribute.getKey().isBlank()) {
                continue;
            }
            String key = attribute.getKey();
            if (TRUNCATED_KEY.equals(key)
                    || key.codePointCount(0, key.length()) > MAX_KEY_CODE_POINTS) {
                truncated = true;
                continue;
            }

            if (IngestMaskingPolicy.isCredentialKey(key) || !key.equals(masking.maskContent(key, false))) continue;
            Object value = scalarValue(attribute.getValue());
            String raw = value.toString();
            String safe = masking.maskValue(key, raw);
            if (!raw.equals(safe)) value = safe;
            if (value instanceof String text
                    && text.codePointCount(0, text.length()) > MAX_VALUE_CODE_POINTS) {
                value = firstCodePoints(text, MAX_VALUE_CODE_POINTS);
                truncated = true;
            }
            if (normalized.put(key, value) != null) {
                truncated = true;
            }
        }

        LinkedHashMap<String, Object> accepted = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : normalized.entrySet()) {
            accepted.put(entry.getKey(), entry.getValue());
            if (!fitsWithMarker(accepted)) {
                accepted.remove(entry.getKey());
                truncated = true;
            }
        }
        if (truncated) {
            accepted.put(TRUNCATED_KEY, true);
        }

        String json = writeJson(accepted);
        if (utf8Length(json) <= MAX_UTF8_BYTES) {
            return json;
        }
        return markerOnly();
    }

    private boolean fitsWithMarker(Map<String, Object> values) {
        LinkedHashMap<String, Object> candidate = new LinkedHashMap<>(values);
        candidate.put(TRUNCATED_KEY, true);
        return utf8Length(writeJson(candidate)) <= MAX_UTF8_BYTES;
    }

    private Object scalarValue(OtlpMetricPayload.Value value) {
        if (value == null) return "";
        if (value.getBoolValue() != null) return value.getBoolValue();
        if (value.getIntValue() != null) return value.getIntValue();
        if (value.getDoubleValue() != null) return value.getDoubleValue();
        String text = value.getStringValue();
        return text != null ? text : "";
    }

    private String firstCodePoints(String value, int count) {
        int end = value.offsetByCodePoints(0, count);
        return value.substring(0, end);
    }

    private int utf8Length(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    private String writeJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException impossibleForScalarMap) {
            return markerOnly();
        }
    }

    private String markerOnly() {
        return "{\"__truncated__\":true}";
    }
}
