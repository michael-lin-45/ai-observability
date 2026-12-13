package com.observability.metrics;

import com.observability.model.MetricDailyRollup;
import com.observability.model.MetricFact;
import com.observability.repository.MetricDailyRollupRepository;
import com.observability.repository.MetricFactRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;

/**
 * Materializes closed UTC natural days (T-1 and earlier) from {@code metric_fact} into
 * {@code metric_daily_rollup} so 30d/90d review queries avoid scanning millions of raw facts.
 *
 * <p>Open current day (T0) is never rolled up; it is read live from {@code metric_fact} and merged
 * at query time by {@link SqlMetricQueryAdapter}.</p>
 */
@Service
public class MetricDailyRollupService {

    private static final Logger LOG = LoggerFactory.getLogger(MetricDailyRollupService.class);

    private final MetricFactRepository factRepository;
    private final MetricDailyRollupRepository rollupRepository;
    private final SqlMetricQueryAdapter sqlAdapter;
    private final Clock clock;
    private final boolean enabled;
    private final int startupLookbackDays;

    @Autowired
    public MetricDailyRollupService(
            MetricFactRepository factRepository,
            MetricDailyRollupRepository rollupRepository,
            SqlMetricQueryAdapter sqlAdapter,
            @Value("${observability.metrics.daily-rollup.enabled:true}") boolean enabled,
            @Value("${observability.metrics.daily-rollup.startup-lookback-days:90}") int startupLookbackDays) {
        this(factRepository, rollupRepository, sqlAdapter, Clock.systemUTC(), enabled, startupLookbackDays);
    }

    MetricDailyRollupService(
            MetricFactRepository factRepository,
            MetricDailyRollupRepository rollupRepository,
            SqlMetricQueryAdapter sqlAdapter,
            Clock clock,
            boolean enabled,
            int startupLookbackDays) {
        this.factRepository = factRepository;
        this.rollupRepository = rollupRepository;
        this.sqlAdapter = sqlAdapter;
        this.clock = clock;
        this.enabled = enabled;
        this.startupLookbackDays = Math.max(0, startupLookbackDays);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmupClosedDaysOnStartup() {
        if (!enabled || startupLookbackDays <= 0) {
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                int upserted = rollupRecentClosedDays(startupLookbackDays);
                if (upserted > 0) {
                    LOG.info("[MetricDailyRollup] startup warmup rolled up {} series across {} closed days",
                            upserted, startupLookbackDays);
                }
            } catch (RuntimeException ex) {
                LOG.warn("[MetricDailyRollup] startup warmup skipped errorType={}", ex.getClass().getSimpleName());
            }
        }, "metric-daily-rollup-warmup");
        worker.setDaemon(true);
        worker.start();
    }

    @Scheduled(cron = "${observability.metrics.daily-rollup.cron:0 15 0 * * *}", zone = "UTC")
    public void scheduledRollupPreviousDay() {
        if (!enabled) {
            return;
        }
        LocalDate yesterday = clock.instant().atZone(ZoneOffset.UTC).toLocalDate().minusDays(1);
        int upserted = rollupDay(yesterday);
        LOG.info("[MetricDailyRollup] scheduled rollup day={} upserted={}", yesterday, upserted);
    }

    /** Rolls up T-1..T-lookbackDays closed UTC days idempotently. */
    public int rollupRecentClosedDays(int lookbackDays) {
        if (lookbackDays <= 0) {
            return 0;
        }
        LocalDate today = clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
        int total = 0;
        for (int offset = 1; offset <= lookbackDays; offset++) {
            total += rollupDay(today.minusDays(offset));
        }
        return total;
    }

    /**
     * Aggregates a single closed UTC natural day into {@code metric_daily_rollup}.
     * Refuses open or future days ({@code dayEnd > todayStartUtc}) to preserve live T0 accuracy.
     */
    @Transactional
    public int rollupDay(LocalDate utcDay) {
        if (utcDay == null) {
            return 0;
        }
        Instant dayStart = utcDay.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant dayEnd = dayStart.plus(Duration.ofDays(1));
        Instant todayStart = clock.instant().truncatedTo(ChronoUnit.DAYS);
        if (dayEnd.isAfter(todayStart)) {
            return 0;
        }
        // Include up to 2 days of prior baseline so cumulative counters/timers compute exact daily delta.
        List<MetricFact> facts = factRepository.findByWindowEndBetweenOrderByWindowEndAsc(
                dayStart.minus(Duration.ofDays(2)), dayEnd);
        if (facts.isEmpty()) {
            return 0;
        }
        List<SqlMetricQueryAdapter.DailyRollupCandidate> candidates =
                sqlAdapter.aggregateClosedDay(facts, dayEnd);
        Instant now = clock.instant();
        int upserted = 0;
        for (SqlMetricQueryAdapter.DailyRollupCandidate candidate : candidates) {
            String key = rollupKey(candidate);
            MetricDailyRollup entity = rollupRepository.findByRollupKey(key).orElseGet(MetricDailyRollup::new);
            entity.setRollupKey(key);
            entity.setSystemKey(candidate.systemKey());
            entity.setMetricId(candidate.metricId());
            entity.setCanonicalName(candidate.canonicalName());
            entity.setDayStart(candidate.dayStart());
            entity.setDayEnd(candidate.dayEnd());
            entity.setInstrument(candidate.instrument());
            entity.setTagsJson(candidate.tagsJson());
            entity.setValue(candidate.point().value());
            entity.setSampleCount(candidate.point().count());
            entity.setSampleSum(candidate.point().sum());
            entity.setP50(candidate.point().p50());
            entity.setP95(candidate.point().p95());
            entity.setP99(candidate.point().p99());
            entity.setBucketCountsJson(candidate.bucketCountsJson());
            entity.setExplicitBoundsJson(candidate.explicitBoundsJson());
            entity.setStatus(candidate.status());
            entity.setLatestObservedAt(candidate.latestObservedAt());
            entity.setRolledUpAt(now);
            rollupRepository.save(entity);
            upserted++;
        }
        return upserted;
    }

    static String rollupKey(SqlMetricQueryAdapter.DailyRollupCandidate c) {
        String raw = String.join("|",
                c.systemKey(),
                c.metricId(),
                c.canonicalName(),
                c.dayStart().toString(),
                c.instrument().name(),
                c.tagsJson() == null ? "{}" : c.tagsJson(),
                c.explicitBoundsJson() == null ? "[]" : c.explicitBoundsJson());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
