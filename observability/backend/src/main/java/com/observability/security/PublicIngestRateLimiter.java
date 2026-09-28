package com.observability.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Small bounded fixed-window limiter for the browser-public ingest boundary. */
public final class PublicIngestRateLimiter {

    private static final Logger LOGGER = LoggerFactory.getLogger(PublicIngestRateLimiter.class);
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int DEFAULT_MAX_ENTRIES = 10_000;
    private final int limit;
    private final Clock clock;
    private final int maxEntries;
    private final String label;
    private long capacityEvictions;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    /** Expiry order makes cleanup proportional to expired windows, not all keys. */
    private final Deque<Expiry> expiryQueue = new ArrayDeque<>();
    private final Object evictionLock = new Object();

    public PublicIngestRateLimiter(int limit) {
        this(limit, Clock.systemUTC(), DEFAULT_MAX_ENTRIES, "unlabelled");
    }

    PublicIngestRateLimiter(int limit, Clock clock) {
        this(limit, clock, DEFAULT_MAX_ENTRIES, "unlabelled");
    }

    PublicIngestRateLimiter(int limit, Clock clock, int maxEntries) {
        this(limit, clock, maxEntries, "unlabelled");
    }

    PublicIngestRateLimiter(int limit, Clock clock, int maxEntries, String label) {
        this.limit = Math.max(1, limit);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxEntries = Math.max(1, maxEntries);
        this.label = label == null || label.isBlank() ? "unlabelled" : label;
    }

    public boolean allow(String clientKey) {
        long now = clock.millis();
        String key = clientKey == null || clientKey.isBlank() ? "unknown" : clientKey;
        synchronized (evictionLock) {
            evictExpired(now);
            Window current = windows.get(key);
            if (current == null) {
                if (windows.size() >= maxEntries) {
                    // 装不下新客户端时拒绝，会把"我们的表满了"伪装成"你请求太多次"：同一个
                    // 429/429001，运维看到的是一个像滥用的故障。改成淘汰最旧窗口并留一条 WARN。
                    if (!evictOldestWindow()) {
                        return false;
                    }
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

    /** Frees one slot by dropping the oldest tracked window; returns false if nothing could be freed. */
    private boolean evictOldestWindow() {
        while (!expiryQueue.isEmpty()) {
            Expiry expiry = expiryQueue.removeFirst();
            Window candidate = windows.get(expiry.key());
            if (candidate != null && candidate.startedAt() == expiry.startedAt()
                    && windows.remove(expiry.key(), candidate)) {
                capacityEvictions++;
                // 限频：满载时每条都打日志会把日志本身变成攻击面。
                if (capacityEvictions == 1 || capacityEvictions % 512 == 0) {
                    LOGGER.warn("rate limiter [{}] full at {} keys; evicted the oldest window to admit a new"
                                    + " client (capacity evictions so far={})",
                            label, maxEntries, capacityEvictions);
                }
                return true;
            }
        }
        return false;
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
