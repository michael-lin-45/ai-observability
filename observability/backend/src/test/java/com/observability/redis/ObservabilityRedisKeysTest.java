package com.observability.redis;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObservabilityRedisKeysTest {

    @Test
    void buildsVersionedEnvironmentScopedKeysAndNormalizesTrailingColon() {
        ObservabilityRedisKeys keys = new ObservabilityRedisKeys("workbuddy:obs:v1:blue:");

        assertThat(keys.key("alerts", "suppress", "7"))
                .isEqualTo("workbuddy:obs:v1:blue:alerts:suppress:7");
        assertThat(keys.prefix("metrics"))
                .isEqualTo("workbuddy:obs:v1:blue:metrics:");
    }

    @Test
    void rejectsSegmentsThatCanEscapeTheNamespace() {
        ObservabilityRedisKeys keys = new ObservabilityRedisKeys("workbuddy:obs:v1:test");

        assertThatThrownBy(() -> keys.key("alerts:suppress", "7"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
