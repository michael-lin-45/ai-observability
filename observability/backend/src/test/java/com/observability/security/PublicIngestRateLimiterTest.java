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
        // 满载时新客户端不该被伪装成"滥用"（同一个 429/429001 会让运维以为是攻击）。
        // 契约改成：淘汰最旧窗口、放行新客户端，并且表的大小仍然有界。
        assertThat(limiter.allow("client-over-capacity")).isTrue();
        assertThat(windowCount(limiter)).isLessThanOrEqualTo(10_000);
        // 被淘汰的是最早那个窗口，而不是新来的客户端被伪装成滥用者。
        assertThat(hasWindow(limiter, "client-0")).isFalse();
        assertThat(hasWindow(limiter, "client-over-capacity")).isTrue();
        assertThat(hasWindow(limiter, "client-9999")).isTrue();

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

    private static boolean hasWindow(PublicIngestRateLimiter limiter, String key) throws Exception {
        Field field = PublicIngestRateLimiter.class.getDeclaredField("windows");
        field.setAccessible(true);
        return ((Map<String, ?>) field.get(limiter)).containsKey(key);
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
