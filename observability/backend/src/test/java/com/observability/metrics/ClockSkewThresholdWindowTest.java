package com.observability.metrics;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClockSkewThresholdWindowTest {

    @Test
    void firesOnlyOnceWhenCountExceedsThresholdThenCanFireAfterRecovery() {
        ClockSkewThresholdWindow window = new ClockSkewThresholdWindow(2);
        long second = 1_000_000_000L;

        assertThat(window.record("system-a", 0).shouldAlert()).isFalse();
        assertThat(window.record("system-a", second).shouldAlert()).isFalse();
        assertThat(window.record("system-a", second * 2).shouldAlert()).isTrue();
        assertThat(window.record("system-a", second * 3).shouldAlert()).isFalse();
        assertThat(window.record("system-a", second * 304).count()).isEqualTo(1);
        assertThat(window.record("system-a", second * 305).count()).isEqualTo(2);
        assertThat(window.record("system-a", second * 306).shouldAlert()).isTrue();
    }

    @Test
    void isolatesSystemsAndUsesStrictlyMoreThanTheThreshold() {
        ClockSkewThresholdWindow window = new ClockSkewThresholdWindow(1);
        long second = 1_000_000_000L;

        assertThat(window.record("system-a", 0).shouldAlert()).isFalse();
        assertThat(window.record("system-b", 0).count()).isEqualTo(1);
        assertThat(window.record("system-a", second).shouldAlert()).isTrue();
    }
}
