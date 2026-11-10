package com.observability.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpMetricPayload;

import java.util.ArrayList;
import java.util.List;

/** Projects the native completion and removes its raw legacy copy before storage. */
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
            if (RAW_COPY.equals(attribute.getKey()) || attribute.getValue() == null
                    || attribute.getValue().getStringValue() == null) {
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

    private static boolean isProtected(OtlpMetricPayload.Attribute attribute) {
        return attribute != null && (COMPLETION.equals(attribute.getKey()) || RAW_COPY.equals(attribute.getKey()));
    }

    private static void strip(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.remove(PRIVATE_FIELDS);
        }
        node.forEach(OpenJiuwenCompletionPolicy::strip);
    }
}
