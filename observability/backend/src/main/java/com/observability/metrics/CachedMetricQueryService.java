package com.observability.metrics;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.redis.ObservabilityRedisKeys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Best-effort Redis cache for governed metric queries.
 *
 * <p>The cache is never authoritative: a miss or any Redis/serialization failure delegates to
 * the configured metric query ports. Only successful, non-empty results are cached. The key
 * contains a SHA-256 query fingerprint so high-cardinality or sensitive tag values are not
 * exposed in Redis key names.</p>
 */
@Slf4j
@Service
@ConditionalOnProperty(
        prefix = "observability.metrics.cache",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public class CachedMetricQueryService {

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final String keyPrefix;
    private final Duration ttl;
    private final Duration freshnessThreshold;
    private final Duration failureCooldown;
    private final Duration redisOpTimeout;
    private final int maxEntryBytes;
    private final Supplier<String> catalogVersion;
    private com.observability.security.AccessRevisionService accessRevisionService;
    private final AtomicLong redisUnavailableUntilEpochMillis = new AtomicLong();
    private final ConcurrentHashMap<String, CompletableFuture<MetricQueryResult>> inFlight =
            new ConcurrentHashMap<>();

    @Autowired(required = false)
    public void setAccessRevisionService(com.observability.security.AccessRevisionService accessRevisionService) {
        this.accessRevisionService = accessRevisionService;
    }

    @Autowired
    public CachedMetricQueryService(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            ObservabilityRedisKeys redisKeys,
            ObjectProvider<BackendMetricCatalog> catalogProvider,
            @Value("${observability.metrics.cache.ttl:PT1M}") Duration ttl,
            @Value("${observability.metrics.freshness-threshold:PT10M}") Duration freshnessThreshold,
            @Value("${observability.metrics.cache.failure-cooldown:PT30S}") Duration failureCooldown,
            @Value("${observability.metrics.cache.op-timeout:PT0.25S}") Duration redisOpTimeout,
            @Value("${observability.metrics.cache.max-entry-bytes:262144}") int maxEntryBytes) {
        this(redis, objectMapper, Clock.systemUTC(), redisKeys, ttl, freshnessThreshold,
                failureCooldown, redisOpTimeout, catalogVersion(catalogProvider), maxEntryBytes);
    }

    CachedMetricQueryService(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            Clock clock,
            String namespace,
            Duration ttl,
            Duration freshnessThreshold,
            int maxEntryBytes) {
        this(redis, objectMapper, clock, namespace, ttl, freshnessThreshold,
                Duration.ofSeconds(30), Duration.ofMillis(250), () -> "bootstrap", maxEntryBytes);
    }

    CachedMetricQueryService(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            Clock clock,
            String namespace,
            Duration ttl,
            Duration freshnessThreshold,
            Supplier<String> catalogVersion,
            int maxEntryBytes) {
        this(redis, objectMapper, clock, namespace, ttl, freshnessThreshold,
                Duration.ofSeconds(30), Duration.ofMillis(250), catalogVersion, maxEntryBytes);
    }

    CachedMetricQueryService(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            Clock clock,
            String namespace,
            Duration ttl,
            Duration freshnessThreshold,
            Duration failureCooldown,
            int maxEntryBytes) {
        this(redis, objectMapper, clock, namespace, ttl, freshnessThreshold,
                failureCooldown, Duration.ofMillis(250), () -> "bootstrap", maxEntryBytes);
    }

    CachedMetricQueryService(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            Clock clock,
            String namespace,
            Duration ttl,
            Duration freshnessThreshold,
            Duration failureCooldown,
            Duration redisOpTimeout,
            int maxEntryBytes) {
        this(redis, objectMapper, clock, namespace, ttl, freshnessThreshold,
                failureCooldown, redisOpTimeout, () -> "bootstrap", maxEntryBytes);
    }

    CachedMetricQueryService(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            Clock clock,
            String namespace,
            Duration ttl,
            Duration freshnessThreshold,
            Duration failureCooldown,
            Duration redisOpTimeout,
            Supplier<String> catalogVersion,
            int maxEntryBytes) {
        this(redis, objectMapper, clock, new ObservabilityRedisKeys(namespace), ttl,
                freshnessThreshold, failureCooldown, redisOpTimeout, catalogVersion, maxEntryBytes);
    }

    private CachedMetricQueryService(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            Clock clock,
            ObservabilityRedisKeys redisKeys,
            Duration ttl,
            Duration freshnessThreshold,
            Duration failureCooldown,
            Duration redisOpTimeout,
            Supplier<String> catalogVersion,
            int maxEntryBytes) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.keyPrefix = redisKeys.prefix("metrics") + "query:";
        this.ttl = requirePositive(ttl, "ttl");
        this.freshnessThreshold = requirePositive(freshnessThreshold, "freshnessThreshold");
        this.failureCooldown = requirePositive(failureCooldown, "failureCooldown");
        this.redisOpTimeout = requirePositive(redisOpTimeout, "redisOpTimeout");
        this.catalogVersion = catalogVersion;
        if (maxEntryBytes <= 0) {
            throw new IllegalArgumentException("maxEntryBytes must be positive");
        }
        this.maxEntryBytes = maxEntryBytes;
    }

    /** Query the best-effort cache first, then the authoritative/hot source chain on a miss. */
    public MetricQueryResult query(MetricQuery query, Supplier<MetricQueryResult> source) {
        if (accessRevisionService != null) {
            // Fail closed before reading cache if revision service is unavailable (Topic 87 §4.3, E03).
            accessRevisionService.currentAccessRevision();
            accessRevisionService.currentRollupRevision();
        }
        return byKey(query, keyPrefix + fingerprint(query), source, false);
    }

    /** C3-only scoped, versioned projection. Never trust data from the generic query key. */
    public MetricQueryResult queryProjection(MetricQuery query, String identity, long generation,
                                             Supplier<MetricQueryResult> source) {
        if (accessRevisionService == null || !query.hasResolvedSystemScope()
                || query.readableSystemKeys().size()!=1 || !identity.matches("[0-9a-f]{64}") || generation<0
                || accessRevisionService.currentAccessRevision()!=query.accessRevision()
                || accessRevisionService.currentRollupRevision()!=query.rollupRevision())
            throw new org.springframework.security.access.AccessDeniedException("M3_STALE_SCOPE");
        String key = keyPrefix + "c3:" + identity + ":" + generation + ":" + fingerprint(query);
        return byKey(query, key, source, true);
    }

    private MetricQueryResult byKey(MetricQuery query, String key, Supplier<MetricQueryResult> source,
                                     boolean projection) {
        if (redisUnavailable()) {
            return loadSingleFlight(key, source, false);
        }
        CacheLookup lookup = read(key, query);
        if (lookup.result() != null) {
            if (projection) {
                String owner = query.readableSystemKeys().get(0);
                if (lookup.result().points().stream().anyMatch(p -> !owner.equals(ScopedMetricQueryResults.extractSystemKey(p))))
                    return source.get();
                log.info("M3_PROJECTION_HIT system={} metric={} access={} key={}", owner, query.metricId(),
                        query.accessRevision(), key.substring(key.lastIndexOf(':')+1));
            }
            return lookup.result();
        }
        if (projection) log.info("M3_PROJECTION_MISS system={} metric={} access={} key={}",
                query.readableSystemKeys().get(0),query.metricId(),query.accessRevision(),key.substring(key.lastIndexOf(':')+1));
        return loadSingleFlight(key, source, lookup.redisAvailable());
    }

    private MetricQueryResult loadSingleFlight(
            String key,
            Supplier<MetricQueryResult> source,
            boolean writeCache) {
        CompletableFuture<MetricQueryResult> leader = new CompletableFuture<>();
        CompletableFuture<MetricQueryResult> existing = inFlight.putIfAbsent(key, leader);
        if (existing != null) {
            return await(existing);
        }
        try {
            MetricQueryResult result = source.get();
            if (writeCache) {
                write(key, result);
            }
            leader.complete(result);
            return result;
        } catch (RuntimeException | Error exception) {
            leader.completeExceptionally(exception);
            throw exception;
        } finally {
            inFlight.remove(key, leader);
        }
    }

    private MetricQueryResult await(CompletableFuture<MetricQueryResult> existing) {
        try {
            return existing.join();
        } catch (CompletionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw exception;
        }
    }

    private CacheLookup read(String key, MetricQuery query) {
        String json;
        try {
            json = redisGetWithTimeout(key);
        } catch (RedisOpTimeoutException timeout) {
            markRedisUnavailable();
            log.debug("[MetricCache] Read timed out after {} ms errorType=Timeout",
                    redisOpTimeout.toMillis());
            return CacheLookup.redisFailure();
        } catch (RuntimeException exception) {
            markRedisUnavailable();
            log.debug("[MetricCache] Read bypassed errorType={}",
                    exception.getClass().getSimpleName());
            return CacheLookup.redisFailure();
        }
        if (json == null || json.isBlank()) {
            return CacheLookup.miss();
        }
        try {
            MetricQueryResult cached = objectMapper.readValue(json, MetricQueryResult.class);
            if (!matches(query, cached) || !cacheable(cached)) {
                log.warn("[MetricCache] Ignored invalid cached entry");
                return CacheLookup.miss();
            }
            return CacheLookup.hit(withCurrentFreshness(cached));
        } catch (JsonProcessingException exception) {
            log.debug("[MetricCache] Corrupt entry bypassed errorType={}",
                    exception.getClass().getSimpleName());
            return CacheLookup.miss();
        }
    }

    private void write(String key, MetricQueryResult result) {
        if (!cacheable(result)) {
            return;
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException exception) {
            log.debug("[MetricCache] Serialization bypassed errorType={}",
                    exception.getClass().getSimpleName());
            return;
        }
        if (json.getBytes(StandardCharsets.UTF_8).length > maxEntryBytes) {
            log.debug("[MetricCache] Entry skipped reason=max-size");
            return;
        }
        try {
            redisSetWithTimeout(key, json);
        } catch (RedisOpTimeoutException timeout) {
            markRedisUnavailable();
            log.debug("[MetricCache] Write timed out after {} ms errorType=Timeout",
                    redisOpTimeout.toMillis());
        } catch (RuntimeException exception) {
            markRedisUnavailable();
            log.debug("[MetricCache] Write bypassed errorType={}",
                    exception.getClass().getSimpleName());
        }
    }

    /**
     * Run a Redis GET with a bounded operation timeout. Even when the configured
     * connect/command timeouts are not honored by the OS TCP stack (e.g. SYN
     * retransmission to a black-hole IP on Windows), this guard ensures cache reads
     * never block the request thread longer than {@link #redisOpTimeout}.
     */
    private String redisGetWithTimeout(String key) {
        CompletableFuture<String> future = CompletableFuture.supplyAsync(
                () -> redis.opsForValue().get(key));
        try {
            return future.get(redisOpTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException timeout) {
            future.cancel(true);
            throw new RedisOpTimeoutException("get", redisOpTimeout);
        } catch (ExecutionException execution) {
            Throwable cause = execution.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IllegalStateException("Unexpected Redis get failure", cause);
        } catch (InterruptedException interrupt) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during Redis get", interrupt);
        }
    }

    private void redisSetWithTimeout(String key, String json) {
        CompletableFuture<Void> future = CompletableFuture.runAsync(
                () -> redis.opsForValue().set(key, json, ttl));
        try {
            future.get(redisOpTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException timeout) {
            future.cancel(true);
            throw new RedisOpTimeoutException("set", redisOpTimeout);
        } catch (ExecutionException execution) {
            Throwable cause = execution.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IllegalStateException("Unexpected Redis set failure", cause);
        } catch (InterruptedException interrupt) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during Redis set", interrupt);
        }
    }

    private static final class RedisOpTimeoutException extends RuntimeException {
        RedisOpTimeoutException(String op, Duration timeout) {
            super("Redis " + op + " exceeded " + timeout.toMillis() + "ms");
        }
    }

    private boolean redisUnavailable() {
        return clock.instant().toEpochMilli() < redisUnavailableUntilEpochMillis.get();
    }

    private void markRedisUnavailable() {
        long unavailableUntil = clock.instant().plus(failureCooldown).toEpochMilli();
        redisUnavailableUntilEpochMillis.accumulateAndGet(unavailableUntil, Math::max);
    }

    private MetricQueryResult withCurrentFreshness(MetricQueryResult cached) {
        Instant now = clock.instant();
        long ageSeconds = Math.max(0L, Duration.between(cached.sourceUpdatedAt(), now).toSeconds());
        MetricDataStatus status = cached.status() == MetricDataStatus.STALE
                || ageSeconds > freshnessThreshold.toSeconds()
                ? MetricDataStatus.STALE
                : MetricDataStatus.FRESH;
        MetricThresholdStatus thresholdStatus = status == MetricDataStatus.FRESH
                ? cached.thresholdStatus()
                : MetricThresholdStatus.UNKNOWN;
        return new MetricQueryResult(
                cached.metricId(),
                cached.canonicalName(),
                cached.window(),
                cached.points(),
                status,
                cached.sourceUpdatedAt(),
                ageSeconds,
                "redis-cache",
                thresholdStatus);
    }

    private boolean cacheable(MetricQueryResult result) {
        return result != null
                && (result.status() == MetricDataStatus.FRESH || result.status() == MetricDataStatus.STALE)
                && result.sourceUpdatedAt() != null
                && result.points() != null
                && !result.points().isEmpty();
    }

    private boolean matches(MetricQuery query, MetricQueryResult cached) {
        if (!query.metricId().equals(cached.metricId())
                || !query.canonicalName().equals(cached.canonicalName())
                || !query.window().equals(cached.window())) {
            return false;
        }
        if (query.hasResolvedSystemScope()) {
            java.util.Set<String> allowed = new java.util.HashSet<>(query.readableSystemKeys());
            if (cached.sourceStates() != null) {
                for (String stateSystem : cached.sourceStates().keySet()) {
                    if (!allowed.contains(stateSystem)) {
                        return false;
                    }
                }
            }
            if (cached.points() != null) {
                for (MetricPoint point : cached.points()) {
                    String pointSystem = ScopedMetricQueryResults.extractSystemKey(point);
                    if (pointSystem != null && !allowed.contains(pointSystem)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private String fingerprint(MetricQuery query) {
        StringBuilder canonical = new StringBuilder(320);
        appendFingerprintField(canonical, catalogVersion.get());
        appendFingerprintField(canonical, query.metricId());
        appendFingerprintField(canonical, query.canonicalName());
        appendFingerprintField(canonical, String.valueOf(query.from().toEpochMilli()));
        appendFingerprintField(canonical, String.valueOf(query.to().toEpochMilli()));
        appendFingerprintField(canonical, query.window());
        appendFingerprintField(canonical, query.systemKey() == null ? "*" : query.systemKey());
        // The authorized range, operation, scopeKind, and monotonic revisions belong in the key:
        // two accounts or revisions must never share one entry (R-41, I-14, Topic 87 §4.3, B12/B13).
        appendFingerprintField(canonical, query.grantedSystemKeys() == null
                ? "!unresolved!" : String.join(",", query.grantedSystemKeys()));
        appendFingerprintField(canonical, query.operation() == null ? "" : query.operation());
        appendFingerprintField(canonical, query.scopeKind() == null ? "" : query.scopeKind());
        appendFingerprintField(canonical, String.valueOf(query.accessRevision()));
        appendFingerprintField(canonical, String.valueOf(query.rollupRevision()));
        appendFingerprintField(canonical, query.ruleVersion() == null ? "" : query.ruleVersion());
        query.tags().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                .forEach(entry -> {
                    appendFingerprintField(canonical, entry.getKey());
                    appendFingerprintField(canonical, entry.getValue());
                });
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private void appendFingerprintField(StringBuilder target, String value) {
        target.append(value.length()).append(':').append(value).append(';');
    }

    private static Duration requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static Supplier<String> catalogVersion(
            ObjectProvider<BackendMetricCatalog> catalogProvider) {
        BackendMetricCatalog catalog = catalogProvider.getIfAvailable(BackendMetricCatalog::new);
        return catalog::catalogVersion;
    }

    private record CacheLookup(MetricQueryResult result, boolean redisAvailable) {

        private static CacheLookup hit(MetricQueryResult result) {
            return new CacheLookup(result, true);
        }

        private static CacheLookup miss() {
            return new CacheLookup(null, true);
        }

        private static CacheLookup redisFailure() {
            return new CacheLookup(null, false);
        }
    }
}
