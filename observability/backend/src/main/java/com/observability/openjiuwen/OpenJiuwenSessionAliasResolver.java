package com.observability.openjiuwen;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Only schema-registered aliases participate; provenance never implies authentication. */
public final class OpenJiuwenSessionAliasResolver {
    public record Candidate(String source, String key, JsonNode value) { }
    public record Resolution(String sessionId, List<String> sourceKeys, String reason) { }

    public Resolution resolve(List<Candidate> candidates, Set<String> acceptedKeys) {
        Set<String> values = new LinkedHashSet<>();
        List<String> sources = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (!acceptedKeys.contains(candidate.key())) continue;
            JsonNode value = candidate.value();
            if (value == null || value.isNull()) continue;
            // An OTLP AnyValue must have exactly one textual representation.
            if (!value.isObject() || value.size() != 1 || !value.path("stringValue").isTextual()) {
                return new Resolution(null, List.copyOf(sources), "INVALID_SESSION_ALIAS");
            }
            String text = value.path("stringValue").textValue().trim();
            if (text.isEmpty()) continue;
            values.add(text);
            sources.add(candidate.source() + ":" + candidate.key());
        }
        if (values.size() > 1) return new Resolution(null, List.copyOf(sources), "CONFLICTING_SESSION_ALIAS");
        return new Resolution(values.isEmpty() ? null : values.iterator().next(), List.copyOf(sources), null);
    }
}
