package com.observability.security;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class PublicIngestRateLimiterTest {

    @Test
    void expiredWindowCanBeReclaimedForTheSameClient() {
        MutableClock clock = new MutableClock();
        PublicIngestRateLimiter limiter = new PublicIngestRateLimiter(1, clock);

        assertThat(limiter.allow("client-a")).isTrue();
        assertThat(limiter.allow("client-a")).isFalse();
        clock.advanceMillis(60_000);
        assertThat(limiter.allow("client-a")).isTrue();
    }

    @Test
    void newClientKeysAreBoundedAndExpiredKeysAreEvicted() throws Exception {
        MutableClock clock = new MutableClock();
        PublicIngestRateLimiter limiter = new PublicIngestRateLimiter(10, clock);

        for (int i = 0; i < 10_000; i++) {
            assertThat(limiter.allow("client-" + i)).isTrue();
        }
        assertThat(limiter.allow("client-over-capacity")).isFalse();
        assertThat(windowCount(limiter)).isLessThanOrEqualTo(10_000);

        clock.advanceMillis(60_000);
        assertThat(limiter.allow("client-after-expiry")).isTrue();
        assertThat(windowCount(limiter)).isLessThanOrEqualTo(10_000);
    }

    @SuppressWarnings("unchecked")
    private static int windowCount(PublicIngestRateLimiter limiter) throws Exception {
        Field field = PublicIngestRateLimiter.class.getDeclaredField("windows");
        field.setAccessible(true);
        return ((Map<String, ?>) field.get(limiter)).size();
    }

    private static final class MutableClock extends Clock {
        private final AtomicLong millis = new AtomicLong(Instant.parse("2026-01-01T00:00:00Z").toEpochMilli());

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }

        void advanceMillis(long amount) {
            millis.addAndGet(amount);
        }
    }
}
