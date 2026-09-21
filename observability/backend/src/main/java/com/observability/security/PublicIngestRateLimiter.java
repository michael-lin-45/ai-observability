package com.observability.security;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Small bounded fixed-window limiter for the browser-public ingest boundary. */
public final class PublicIngestRateLimiter {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int DEFAULT_MAX_ENTRIES = 10_000;
    private final int limit;
    private final Clock clock;
    private final int maxEntries;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    /** Expiry order makes cleanup proportional to expired windows, not all keys. */
    private final Deque<Expiry> expiryQueue = new ArrayDeque<>();
    private final Object evictionLock = new Object();

    public PublicIngestRateLimiter(int limit) {
        this(limit, Clock.systemUTC(), DEFAULT_MAX_ENTRIES);
    }

    PublicIngestRateLimiter(int limit, Clock clock) {
        this(limit, clock, DEFAULT_MAX_ENTRIES);
    }

    PublicIngestRateLimiter(int limit, Clock clock, int maxEntries) {
        this.limit = Math.max(1, limit);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxEntries = Math.max(1, maxEntries);
    }

    public boolean allow(String clientKey) {
        long now = clock.millis();
        String key = clientKey == null || clientKey.isBlank() ? "unknown" : clientKey;
        synchronized (evictionLock) {
            evictExpired(now);
            Window current = windows.get(key);
            if (current == null) {
                if (windows.size() >= maxEntries) {
                    return false;
                }
                windows.put(key, new Window(now, 1));
                expiryQueue.addLast(new Expiry(key, now));
                return true;
            }
            if (now - current.startedAt() >= WINDOW.toMillis()) {
                windows.put(key, new Window(now, 1));
                expiryQueue.addLast(new Expiry(key, now));
                return true;
            }
            if (current.count() >= limit) {
                return false;
            }
            current.count++;
            return true;
        }
    }

    private void evictExpired(long now) {
        while (!expiryQueue.isEmpty()
                && now - expiryQueue.peekFirst().startedAt() >= WINDOW.toMillis()) {
            Expiry expiry = expiryQueue.removeFirst();
            Window current = windows.get(expiry.key());
            if (current != null && current.startedAt() == expiry.startedAt()) {
                windows.remove(expiry.key(), current);
            }
        }
    }

    private record Expiry(String key, long startedAt) {
    }

    private static final class Window {
        private final long startedAt;
        private int count;

        private Window(long startedAt, int count) {
            this.startedAt = startedAt;
            this.count = count;
        }

        private long startedAt() {
            return startedAt;
        }

        private int count() {
            return count;
        }
    }
}
