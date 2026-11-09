package com.observability.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpMetricPayload;

import java.util.ArrayList;
import java.util.List;

/** Removes provider reasoning from the native completion before any storage projection. */
public final class OpenJiuwenCompletionPolicy {
    private static final String COMPLETION = "gen_ai.completion";
    private static final List<String> PRIVATE_FIELDS = List.of("reasoning_content", "reasoningContent", "reasoning");

    private OpenJiuwenCompletionPolicy() {
    }

    public static List<OtlpMetricPayload.Attribute> project(List<OtlpMetricPayload.Attribute> attributes,
                                                            ObjectMapper mapper) {
        if (attributes == null || attributes.stream().noneMatch(OpenJiuwenCompletionPolicy::isCompletion)) {
            return attributes;
        }
        List<OtlpMetricPayload.Attribute> safe = new ArrayList<>(attributes.size());
        for (OtlpMetricPayload.Attribute attribute : attributes) {
            if (!isCompletion(attribute)) {
                safe.add(attribute);
                continue;
            }
            if (attribute.getValue() == null || attribute.getValue().getStringValue() == null) {
                continue;
            }
            try {
                JsonNode body = mapper.reader()
                        .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                                DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readTree(attribute.getValue().getStringValue());
                if (body == null || (!body.isObject() && !body.isArray())) {
                    continue;
                }
                strip(body);
                var value = new OtlpMetricPayload.Value();
                value.setStringValue(mapper.writeValueAsString(body));
                var projected = new OtlpMetricPayload.Attribute();
                projected.setKey(COMPLETION);
                projected.setValue(value);
                safe.add(projected);
            } catch (JsonProcessingException invalid) {
                // An undecodable completion cannot be inspected safely.
            }
        }
        return safe;
    }

    private static boolean isCompletion(OtlpMetricPayload.Attribute attribute) {
        return attribute != null && COMPLETION.equals(attribute.getKey());
    }

    private static void strip(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.remove(PRIVATE_FIELDS);
        }
        node.forEach(OpenJiuwenCompletionPolicy::strip);
    }
}
