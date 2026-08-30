package com.observability.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BoundedJsonAttributesTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final BoundedJsonAttributes bounded = new BoundedJsonAttributes(objectMapper);

    @Test
    void boundsUtf8BytesKeepsJsonValidAndIsOrderDeterministic() throws Exception {
        String largeUnicode = "中文😀\"\\\n".repeat(900);
        List<OtlpMetricPayload.Attribute> attributes = new ArrayList<>();
        for (int i = 39; i >= 0; i--) {
            attributes.add(stringAttribute("key-" + i, largeUnicode + i));
        }

        String json = bounded.serialize(attributes);
        assertThat(json.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(8192);
        JsonNode parsed = objectMapper.readTree(json);
        assertThat(parsed.isObject()).isTrue();
        assertThat(parsed.path("__truncated__").asBoolean()).isTrue();

        Collections.reverse(attributes);
        assertThat(bounded.serialize(attributes)).isEqualTo(json);
    }

    @Test
    void preservesScalarTypesAndEscapesShortValues() throws Exception {
        OtlpMetricPayload.Attribute integer = new OtlpMetricPayload.Attribute();
        integer.setKey("attempt");
        OtlpMetricPayload.Value integerValue = new OtlpMetricPayload.Value();
        integerValue.setIntValue(3L);
        integer.setValue(integerValue);

        OtlpMetricPayload.Attribute bool = new OtlpMetricPayload.Attribute();
        bool.setKey("retryable");
        OtlpMetricPayload.Value boolValue = new OtlpMetricPayload.Value();
        boolValue.setBoolValue(true);
        bool.setValue(boolValue);

        String json = bounded.serialize(List.of(
                stringAttribute("message", "quoted \"value\" and slash \\ line\nnext"),
                integer,
                bool));
        JsonNode parsed = objectMapper.readTree(json);

        assertThat(parsed.path("message").asText())
                .isEqualTo("quoted \"value\" and slash \\ line\nnext");
        assertThat(parsed.path("attempt").asLong()).isEqualTo(3L);
        assertThat(parsed.path("retryable").asBoolean()).isTrue();
        assertThat(parsed.has("__truncated__")).isFalse();
    }

    @Test
    void capsAStringByUnicodeCodePointsWithoutSplittingEmoji() throws Exception {
        String json = bounded.serialize(List.of(
                stringAttribute("unicode", "😀".repeat(700))));
        JsonNode parsed = objectMapper.readTree(json);

        String value = parsed.path("unicode").asText();
        assertThat(value.codePointCount(0, value.length())).isEqualTo(512);
        assertThat(value).doesNotContain("�");
        assertThat(parsed.path("__truncated__").asBoolean()).isTrue();
    }

    @Test
    void emptyInputProducesAnEmptyObject() throws Exception {
        assertThat(objectMapper.readTree(bounded.serialize(null)).size()).isZero();
        assertThat(objectMapper.readTree(bounded.serialize(List.of())).size()).isZero();
    }

    private OtlpMetricPayload.Attribute stringAttribute(String key, String value) {
        OtlpMetricPayload.Attribute attribute = new OtlpMetricPayload.Attribute();
        attribute.setKey(key);
        OtlpMetricPayload.Value attributeValue = new OtlpMetricPayload.Value();
        attributeValue.setStringValue(value);
        attribute.setValue(attributeValue);
        return attribute;
    }
}
