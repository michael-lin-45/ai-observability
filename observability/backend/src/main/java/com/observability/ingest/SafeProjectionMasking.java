package com.observability.ingest;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** New reliable-event projection values only. Never rewrites envelope or causal identity. */
public final class SafeProjectionMasking {
    private static final Set<String> REFERENCES = Set.of("context_version", "caused_by_event_id", "epoch");
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    private final IngestMaskingPolicy policy = new IngestMaskingPolicy();

    public Map<String,Object> mask(Map<String,Object> source) {
        var safe = new LinkedHashMap<String,Object>();
        source.forEach((key, value) -> {
            if (IngestMaskingPolicy.isCredentialKey(key)) return;
            if (value instanceof Map<?, ?> || value instanceof List<?>) {
                var node = policy.maskTree(key, JSON.valueToTree(value), false);
                safe.put(key, JSON.convertValue(node, Object.class));
                return;
            }
            String text = null;
            if (value instanceof String string) text = string;
            else if (value instanceof Number number) {
                try {
                    var decimal = new BigDecimal(number.toString()).stripTrailingZeros();
                    // No arbitrary exponent expansion from a custom/non-finite numeric value.
                    if (Math.abs((long)decimal.scale()) > 1024 || decimal.precision() > 1024)
                        throw new NumberFormatException();
                    text = decimal.toPlainString();
                } catch (NumberFormatException invalid) {
                    throw new IllegalArgumentException("SAFE_PROJECTION_VALUE_INVALID");
                }
            }
            String masked = text == null ? null : policy.maskValue(key, text);
            boolean changed = text != null && !text.equals(masked);
            if (changed && REFERENCES.contains(key))
                throw new IllegalArgumentException("UNSAFE_PROJECTION_REFERENCE");
            safe.put(key, changed ? masked : value);
        });
        return safe;
    }

}
