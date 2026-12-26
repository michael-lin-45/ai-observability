package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.SpanEntity;
import java.util.List;
import java.util.Map;

/** Only the entry span carries the final turn receipt. Never derive zeroes from absent child spans. */
final class ModelTokenSplit {
    private ModelTokenSplit() {}

    static Map<String, Long> read(List<SpanEntity> spans, ObjectMapper mapper) {
        SpanEntity root = null;
        for (var span : spans) {
            if (span.getParentSpanId() != null && !span.getParentSpanId().isBlank()) continue;
            if (root != null) return null;
            root = span;
        }
        if (root == null || root.getAttributes() == null) return null;
        try {
            var data = mapper.readTree(root.getAttributes());
            if (data == null || !data.has("ai.turn.control")) return null;
            var split = new java.util.LinkedHashMap<String, Long>();
            for (var part : List.of("control", "business", "total", "control_calls")) {
                var raw = data.path("ai.turn." + part).asText();
                if (!raw.matches("[0-9]{1,10}")) return null;
                long value = Long.parseLong(raw);
                if (value > Integer.MAX_VALUE) return null;
                split.put(part, value);
            }
            if (split.get("control") + split.get("business") != split.get("total")
                    || (split.get("control_calls") == 0 && split.get("control") != 0)) return null;
            return Map.copyOf(split);
        } catch (java.io.IOException malformed) {
            return null;
        }
    }
}
