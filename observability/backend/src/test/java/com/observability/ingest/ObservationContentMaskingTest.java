package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ObservationContentMaskingTest {
    private final IngestMaskingPolicy masking = new IngestMaskingPolicy();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void structuredClassificationPreservesDirectoryAndRemovesNestedCredentials() throws Exception {
        var source = json.createObjectNode();
        source.put("name", "推荐商品");
        source.putArray("actIds").add("275661").add("506661");
        source.put("accountNo", "001234567890");
        source.put("email", "fixture@example.test");
        source.put("amount", 20000);
        source.putArray("nested").addObject().put("apiKey", "fixtureCredential").put("phone", "13800138000");
        source.put("serialized", json.createObjectNode().put("password", "fixturePassword")
                .put("idCard", "11010119900101123X").toString());
        var stored = json.readTree(masking.maskContent(source.toString(), false));
        assertThat(stored.get("name").asText()).isEqualTo("推荐商品");
        assertThat(stored.get("actIds").get(1).asText()).isEqualTo("506661");
        assertThat(stored.get("accountNo").asText()).isEqualTo("****7890");
        assertThat(stored.get("email").asText()).isEqualTo("f***@example.test");
        assertThat(stored.get("amount").asInt()).isEqualTo(20000);
        assertThat(stored.get("nested").get(0).has("apiKey")).isFalse();
        assertThat(stored.get("nested").get(0).get("phone").asText()).isEqualTo("138****8000");
        assertThat(json.readTree(stored.get("serialized").asText()).get("idCard").asText()).isEqualTo("****123X");
        assertThat(stored.toString()).doesNotContain("fixturePassword", "fixtureCredential", "11010119900101123X");
        var enhanced = json.readTree(masking.maskContent(stored.toString(), true));
        assertThat(enhanced.get("amount").asText()).isEqualTo("[已隐藏]");
        assertThat(enhanced.get("actIds")).isEqualTo(stored.get("actIds"));
    }

    @Test
    void masksCredentialsInUnstructuredTextAndNumbersWithFinanceContext() {
        assertThat(masking.maskContent("联系 +86 138-0013-8000", false)).isEqualTo("联系 138****8000");
        assertThat(masking.maskContent(
                "-----BEGIN RSA PRIVATE KEY-----\nfixture-only\n-----END RSA PRIVATE KEY-----", false))
                .isEqualTo("[已隐藏]");
        String raw = "亲爱的，余额 32,000.00 元，手机 13800138000，Authorization: Bearer samplePrivateToken";
        assertThat(masking.maskContent(raw, false)).contains("32,000.00", "138****8000")
                .doesNotContain("samplePrivateToken");
        assertThat(masking.maskContent(raw, true)).contains("余额 [已隐藏]", "138****8000")
                .doesNotContain("32,000.00", "samplePrivateToken");
    }
    @Test
    void accountDisplayAndDerivedSharesRemainProtectedWhenEnabled() {
        var text = "{\"available\":\"85300.00\",\"reply\":\"预计份额: 20000.0\",\"options\":{\"available\":true}}";
        assertThat(masking.maskContent(text, false)).isEqualTo(text);
        assertThat(masking.maskContent(text, true)).doesNotContain("85300", "20000")
                .contains("\"available\":true");
    }
}
