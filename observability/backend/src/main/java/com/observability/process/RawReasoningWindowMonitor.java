package com.observability.process;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Access-change callback plus periodic expiry/grant fallback, independent of a blocked writer. */
final class RawReasoningWindowMonitor implements AutoCloseable {
    private final RawReasoningWindow window;
    private final RawReasoningWindow.Binding binding;
    private final ScheduledFuture<?> scheduled;

    RawReasoningWindowMonitor(RawReasoningWindow window, RawReasoningWindow.Binding binding,
                              ScheduledExecutorService scheduler, Duration interval) {
        this.window = Objects.requireNonNull(window);
        this.binding = Objects.requireNonNull(binding);
        long millis = Objects.requireNonNull(interval).toMillis();
        if (millis < 1 || millis > 1000) throw new IllegalArgumentException("Invalid RAW monitor interval");
        this.scheduled = Objects.requireNonNull(scheduler)
                .scheduleWithFixedDelay(this::check, millis, millis, TimeUnit.MILLISECONDS);
    }

    /** The permission/session owner invokes this after a committed access change. */
    void onAccessChanged() { check(); }

    private void check() {
        try {
            if (!window.revalidate() || !window.checkConnection()) stop();
        } catch (RuntimeException failure) {
            window.cancel(binding);
            stop();
        }
    }

    private void stop() {
        // A first scheduler tick may race construction; the next tick will also stop.
        if (scheduled != null) scheduled.cancel(false);
    }

    @Override public void close() {
        window.cancel(binding);
        stop();
    }
}
