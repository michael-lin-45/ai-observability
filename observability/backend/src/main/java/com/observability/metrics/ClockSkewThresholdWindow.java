package com.observability.metrics;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;

/** Bounded-per-system, monotonic five-minute threshold detector; never performs I/O. */
final class ClockSkewThresholdWindow {

    private static final long WINDOW_NANOS = Duration.ofMinutes(5).toNanos();
    private static final int MAX_SYSTEMS = 2048;

    private final int threshold;
    private final Map<String, Window> systems = new HashMap<>();

    ClockSkewThresholdWindow(int threshold) {
        if (threshold < 1) throw new IllegalArgumentException("threshold must be positive");
        this.threshold = threshold;
    }

    Decision record(String systemKey, long monotonicNanos) {
        Window window = getOrCreate(systemKey);
        if (window == null) return new Decision(0, false);
        synchronized (window) {
            while (!window.events.isEmpty()
                    && monotonicNanos - window.events.peek() >= WINDOW_NANOS) {
                window.events.poll();
            }
            window.events.add(monotonicNanos);
            int count = window.events.size();
            boolean shouldAlert = count > threshold && !window.alerted;
            if (shouldAlert) window.alerted = true;
            if (count <= threshold) window.alerted = false;
            return new Decision(count, shouldAlert);
        }
    }

    private synchronized Window getOrCreate(String systemKey) {
        String key = systemKey == null || systemKey.isBlank() ? "UNKNOWN" : systemKey;
        Window window = systems.get(key);
        if (window != null) return window;
        if (systems.size() >= MAX_SYSTEMS) return null;
        window = new Window();
        systems.put(key, window);
        return window;
    }

    record Decision(int count, boolean shouldAlert) {
    }

    private static final class Window {
        private final PriorityQueue<Long> events = new PriorityQueue<>();
        private boolean alerted;
    }
}
