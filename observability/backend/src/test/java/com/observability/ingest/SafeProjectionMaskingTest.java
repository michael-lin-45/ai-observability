package com.observability.ingest;

import org.junit.jupiter.api.Test;
import java.util.Map;
import java.math.BigDecimal;
import static org.assertj.core.api.Assertions.*;

class SafeProjectionMaskingTest {
    final SafeProjectionMasking policy = new SafeProjectionMasking();

    @Test void scalarTextUsesExistingFourClassesWithoutMaskingNamesOrNineteenDigitOrders() {
        var input = Map.<String,Object>of("input_summary", "张三 phone 13800138000 id 110101199001011234 card 6222021234567890 sk-FAKE0000000000000000 order 2026101712345678901");
        var result = policy.mask(input);
        assertThat(result.get("input_summary").toString()).doesNotContain("13800138000", "110101199001011234",
                "6222021234567890", "sk-FAKE0000000000000000").contains("张三", "2026101712345678901");
        assertThat(input.get("input_summary").toString()).contains("13800138000");
    }

    @Test void numericPiiCannotBypassMaskingViaIntegerDecimalOrExponent() {
        for (Number value : new Number[]{13800138000L, new BigDecimal("13800138000.00"), new BigDecimal("1.3800138E10")}) {
            assertThat(policy.mask(Map.of("input_summary", value)).get("input_summary")).isEqualTo("138****8000");
        }
    }

    @Test void ordinaryScalarsAndCausalReferencesRemainExactlyTypedAndValued() {
        var input = Map.<String,Object>of("tokens", 42, "confidence", 0.75, "rerouted", false,
                "context_version", "cv1_example", "caused_by_event_id", "event-123", "epoch", 2);
        assertThat(policy.mask(input)).isEqualTo(input);
    }

    @Test void unsafeCausalReferenceIsRejectedNotSilentlyRewrittenIntoADifferentJoinKey() {
        for (String key : new String[]{"context_version", "caused_by_event_id", "epoch"}) {
            assertThatThrownBy(() -> policy.mask(Map.of(key, "13800138000")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("UNSAFE_PROJECTION_REFERENCE");
        }
    }
}
