package com.observability.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpMetricPayload;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Projects native completion and keeps raw reasoning fields off the ordinary Trace path. */
public final class OpenJiuwenCompletionPolicy {
    private static final String COMPLETION = "gen_ai.completion";
    private static final String RAW_COPY = "response_string";
    private static final List<String> PRIVATE_FIELDS = List.of("reasoning_content", "reasoningContent", "reasoning");

    private OpenJiuwenCompletionPolicy() {
    }

    public static List<OtlpMetricPayload.Attribute> project(List<OtlpMetricPayload.Attribute> attributes,
                                                            ObjectMapper mapper) {
        if (attributes == null || attributes.stream().noneMatch(OpenJiuwenCompletionPolicy::isProtected)) {
            return attributes;
        }
        List<OtlpMetricPayload.Attribute> safe = new ArrayList<>(attributes.size());
        for (OtlpMetricPayload.Attribute attribute : attributes) {
            if (!isProtected(attribute)) {
                safe.add(attribute);
                continue;
            }
            if (!COMPLETION.equals(attribute.getKey()) || attribute.getValue() == null) {
                continue;
            }
            String completion = projectCompletion(attribute.getValue().getStringValue(), mapper);
            if (completion != null) {
                var value = new OtlpMetricPayload.Value();
                value.setStringValue(completion);
                var projected = new OtlpMetricPayload.Attribute();
                projected.setKey(COMPLETION);
                projected.setValue(value);
                safe.add(projected);
            }
        }
        return safe;
    }

    public static Map<String, String> projectLegacyAttributes(Map<String, String> attributes,
                                                              ObjectMapper mapper) {
        boolean hasCompletion = attributes.containsKey(COMPLETION);
        if (!hasCompletion && attributes.keySet().stream().noneMatch(OpenJiuwenCompletionPolicy::isPrivateAttribute)) {
            return attributes;
        }
        Map<String, String> projected = new LinkedHashMap<>(attributes);
        projected.keySet().removeIf(OpenJiuwenCompletionPolicy::isPrivateAttribute);
        if (hasCompletion) {
            projected.compute(COMPLETION, (key, value) -> projectCompletion(value, mapper));
        }
        return projected;
    }

    private static String projectCompletion(String raw, ObjectMapper mapper) {
        if (raw == null) {
            return null;
        }
        try {
            JsonNode body = mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                            DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(raw);
            if (body == null || (!body.isObject() && !body.isArray())) {
                return null;
            }
            strip(body);
            return mapper.writeValueAsString(body);
        } catch (JsonProcessingException invalid) {
            // An undecodable completion cannot be inspected safely.
            return null;
        }
    }

    private static boolean isProtected(OtlpMetricPayload.Attribute attribute) {
        return attribute != null && (COMPLETION.equals(attribute.getKey()) || isPrivateAttribute(attribute.getKey()));
    }

    private static boolean isPrivateAttribute(String key) {
        return RAW_COPY.equals(key) || (key != null && PRIVATE_FIELDS.contains(key));
    }

    private static void strip(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.remove(PRIVATE_FIELDS);
        }
        node.forEach(OpenJiuwenCompletionPolicy::strip);
    }
}
