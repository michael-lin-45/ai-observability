package com.observability.ingest;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class StableUserTokenContractTest {
    @Test void matchesExistingProducerNamespaceAndNeverCollapsesTwoMaskedUserIds() throws Exception {
        var policy = new IngestMaskingPolicy();
        String first = policy.maskValue("user.id", "13800138000");
        byte[] expected = java.security.MessageDigest.getInstance("SHA-256")
                .digest("user:13800138000".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(first).isEqualTo(java.util.HexFormat.of().formatHex(expected, 0, 16));
        for (String alias : java.util.List.of("user.id", "user_id", "userId")) {
            assertThat(policy.maskValue(alias, " 13800138000 ")).isEqualTo(first);
            assertThat(policy.maskValue(alias, first)).isEqualTo(first);
        }
        assertThat(policy.maskValue("user.id", "13899998000")).isNotEqualTo(first);
        assertThat(policy.maskValue("message", "13800138000")).isEqualTo("138****8000");
        assertThat(policy.maskValue("user.id", "normal-user")).matches("[a-f0-9]{32}");
        assertThat(policy.maskValue("user.id", null)).isNull();
    }
}
