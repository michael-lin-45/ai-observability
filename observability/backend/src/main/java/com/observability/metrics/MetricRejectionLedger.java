package com.observability.metrics;

import com.observability.ingest.IngestMaskingPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded rejection ledger. Hot path only increments memory; a scheduled flush
 * folds counts into {@code obs_metric_rejection}. Detail never stores attribute values.
 */
@Component
@Slf4j
public class MetricRejectionLedger {

    public static final String OVERFLOW = "__overflow__";

    private static final int SOURCE_LIMIT = 192;
    private final ObsMetricRejectionRepository repository;
    private final int maxKeys;
    private final ConcurrentHashMap<Key, AtomicLong> pending = new ConcurrentHashMap<>();
    private volatile int clockSkewAlertThreshold = 10;
    private volatile ClockSkewThresholdWindow clockSkewThresholdWindow = new ClockSkewThresholdWindow(10);
    private Counter unmappedCounter;

    @Autowired(required = false)
    void registerGovernanceCounter(MeterRegistry registry) {
        // JVM-local rejection attempts, not durable truth. No untrusted/high-cardinality tags.
        unmappedCounter = Counter.builder("obs.metric.unmapped.count")
                .description("Unmapped metric ingestion attempts; excludes system identity failures")
                .register(registry);
    }

    @Autowired
    public MetricRejectionLedger(
            ObsMetricRejectionRepository repository,
            @Value("${observability.rejection.max-keys:2048}") int maxKeys) {
        this.repository = repository;
        this.maxKeys = maxKeys;
    }

    /** In-memory ledger for parser unit tests that do not open a database. */
    public static MetricRejectionLedger memoryOnly() {
        return new MetricRejectionLedger(null, 2048);
    }

    public void record(String systemKey, String name, String reason, Throwable cause) {
        if ("UNMAPPED".equals(reason) && unmappedCounter != null) {
            unmappedCounter.increment();
        }
        Key key = sourceKey(systemKey, name, reason);
        if (!pending.containsKey(key) && pending.size() >= maxKeys) {
            key = new Key(key.systemKey, OVERFLOW, reason);
        }
        pending.computeIfAbsent(key, ignoredKey -> new AtomicLong()).incrementAndGet();
        if (reason != null && reason.startsWith("CLOCK_SKEW_")) {
            ClockSkewThresholdWindow.Decision decision = clockSkewThresholdWindow
                    .record(key.systemKey, System.nanoTime());
            if (decision.shouldAlert()) {
                log.warn("[ClockSkew] threshold exceeded systemKey={} count={} threshold={} window=PT5M; ingest continues",
                        key.systemKey, decision.count(), clockSkewAlertThreshold);
            }
        }
    }

    @Value("${observability.ingest.clock-skew.alert-threshold:10}")
    void configureClockSkewAlertThreshold(int threshold) {
        if (threshold < 1) {
            throw new IllegalArgumentException("clock-skew alert threshold must be positive");
        }
        this.clockSkewAlertThreshold = threshold;
        this.clockSkewThresholdWindow = new ClockSkewThresholdWindow(threshold);
    }

    private static Key sourceKey(String systemKey, String name, String reason) {
        String system = systemKey == null ? "UNKNOWN" : systemKey;
        String source = name == null || name.isBlank() ? "(blank)" : name;
        // Check the whole source before the column limit can split a sensitive value.
        // Distinct redacted names must not collapse into one counter for the same system/reason.
        boolean sensitive = IngestMaskingPolicy.wouldMaskText(source);
        int end = Math.min(SOURCE_LIMIT, source.length());
        if (end < source.length() && Character.isHighSurrogate(source.charAt(end - 1))) end--;
        String bounded = source.substring(0, end);
        if (sensitive || (end < source.length() && IngestMaskingPolicy.wouldMaskText(bounded))) {
            bounded = "[REDACTED]#" + sha256(system + "|" + bounded + "|" + reason);
        }
        return new Key(system, bounded, reason);
    }

    public long pendingCount(String systemKey, String name, String reason) {
        AtomicLong value = pending.get(sourceKey(systemKey, name, reason));
        return value == null ? 0 : value.get();
    }

    public long unmappedCount(String systemKey) {
        return pending.entrySet().stream()
                .filter(entry -> entry.getKey().systemKey.equals(systemKey))
                .filter(entry -> "UNMAPPED".equals(entry.getKey().reason))
                .mapToLong(entry -> entry.getValue().get())
                .sum();
    }

    /** Pending clock-skew counts are included when persistence is unavailable. */
    public long pendingClockSkewCount() {
        return pending.entrySet().stream()
                .filter(entry -> entry.getKey().reason.startsWith("CLOCK_SKEW_"))
                .mapToLong(entry -> entry.getValue().get())
                .sum();
    }

    public long pendingClockSkewCount(java.util.Collection<String> systems) {
        return pending.entrySet().stream().filter(e -> systems.contains(e.getKey().systemKey))
                .filter(e -> e.getKey().reason!=null && e.getKey().reason.startsWith("CLOCK_SKEW_"))
                .mapToLong(e -> e.getValue().get()).sum();
    }

    @Scheduled(fixedDelayString = "${observability.rejection.flush-interval:PT30S}")
    public void flush() {
        if (pending.isEmpty()) {
            return;
        }
        List<Key> keys = new ArrayList<>(pending.keySet());
        Instant now = Instant.now();
        for (Key key : keys) {
            AtomicLong counter = pending.remove(key);
            if (counter == null) {
                continue;
            }
            long amount = counter.get();
            if (amount <= 0) {
                continue;
            }
            if (repository == null) {
                pending.merge(key, new AtomicLong(amount), (left, right) -> {
                    left.addAndGet(right.get());
                    return left;
                });
                continue;
            }
            try {
                persist(key, amount, now);
            } catch (RuntimeException persistenceFailure) {
                pending.merge(key, new AtomicLong(amount), (current, retry) -> {
                    current.addAndGet(retry.get());
                    return current;
                });
                log.warn("[RejectionLedger] Persist failed reason={} errorType={} retryScheduled=true",
                        key.reason, persistenceFailure.getClass().getSimpleName());
            }
        }
    }

    private void persist(Key key, long amount, Instant now) {
        String detail = "reason=" + key.reason;
        String hash = sha256(key.systemKey + "|" + key.name + "|" + key.reason);
        try {
            upsert(key, amount, now, detail, hash);
        } catch (DataIntegrityViolationException race) {
            upsert(key, amount, now, detail, hash);
        }
    }

    private void upsert(Key key, long amount, Instant now, String detail, String hash) {
        ObsMetricRejection row = repository
                .findBySystemKeyAndSourceMetricNameAndReason(key.systemKey, key.name, key.reason)
                .orElseGet(ObsMetricRejection::new);
        if (row.getSystemKey() == null) {
            row.setSystemKey(key.systemKey);
            row.setSourceMetricName(key.name);
            row.setReason(key.reason);
            row.setFirstSeenAt(now);
            row.setCountValue(0);
        }
        row.setCountValue(row.getCountValue() + amount);
        row.setLastSeenAt(now);
        row.setDetail(detail);
        row.setSampleHash(hash);
        repository.saveAndFlush(row);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            return "unavailable";
        }
    }

    public record Key(String systemKey, String name, String reason) {
    }
}
