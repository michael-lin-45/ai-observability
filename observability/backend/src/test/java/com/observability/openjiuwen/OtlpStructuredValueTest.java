package com.observability.openjiuwen;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class OtlpStructuredValueTest {
    final ObjectMapper mapper = new ObjectMapper();

    @Test void existingScalarSerializationAndMetricSourceIdentityStayByteForByteCompatible() throws Exception {
        var value=new OtlpMetricPayload.Value(); value.setIntValue(42L);
        assertThat(mapper.writeValueAsString(value)).isEqualTo(
                "{\"stringValue\":\"42\",\"intValue\":42,\"doubleValue\":null,\"boolValue\":null}");
    }

    @Test void ordinaryArrayAttributeIsNotSilentlyEmptyAndStillCannotActAsAnIdentityAlias() throws Exception {
        var value = mapper.readValue("""
                {"arrayValue":{"values":[{"stringValue":"normal"},{"boolValue":false},{"intValue":"42"}]}}
                """, OtlpMetricPayload.Value.class);
        assertThat(value.getStringValue()).isNotBlank();
        assertThat(mapper.readTree(value.getStringValue())).isEqualTo(mapper.readTree("[\"normal\",false,\"42\"]"));
        assertThat(value.hasUnsupportedIdentity()).isTrue();
    }

    @Test void ordinaryKeyValueListIsNotSilentlyEmptyAndStillCannotActAsAnIdentityAlias() throws Exception {
        var value = mapper.readValue("""
                {"kvlistValue":{"values":[{"key":"nested","value":{"stringValue":"kept"}}]}}
                """, OtlpMetricPayload.Value.class);
        assertThat(value.getStringValue()).isNotBlank();
        assertThat(mapper.readTree(value.getStringValue())).isEqualTo(mapper.readTree("{\"nested\":\"kept\"}"));
        assertThat(value.hasUnsupportedIdentity()).isTrue();
    }
}
