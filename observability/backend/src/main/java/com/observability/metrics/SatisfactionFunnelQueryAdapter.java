package com.observability.metrics;

import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Component("satisfactionFunnelQueryAdapter")
public class SatisfactionFunnelQueryAdapter implements MetricQueryPort {

    /** Shared short-lived read-through snapshot for QLT-021/022/023 batch queries. */
    private static final Duration SNAPSHOT_TTL = Duration.ofSeconds(5);

    private final SessionRepository legacyRepository;
    private final SessionTurnRepository sessionTurnRepository;
    private final AnswerFeedbackRepository answerFeedbackRepository;
    private final AnswerPresentedRepository answerPresentedRepository;
    private final BackendMetricCatalog catalog;
    private final Clock clock;
    private final Duration freshnessThreshold;
    private final Object snapshotLock = new Object();
    private volatile AnswerSnapshot snapshot;

    @Autowired
    public SatisfactionFunnelQueryAdapter(
            SessionRepository legacyRepository,
            SessionTurnRepository sessionTurnRepository,
            AnswerFeedbackRepository answerFeedbackRepository,
            AnswerPresentedRepository answerPresentedRepository,
            BackendMetricCatalog catalog,
            @Value("${observability.metrics.freshness-threshold:PT10M}") Duration freshnessThreshold) {
        this(legacyRepository, sessionTurnRepository, answerFeedbackRepository, answerPresentedRepository,
                catalog, Clock.systemUTC(), freshnessThreshold);
    }

    /** Compatibility constructor for callers that only exercise the legacy session projection. */
    public SatisfactionFunnelQueryAdapter(
            SessionRepository repository,
            BackendMetricCatalog catalog,
            Duration freshnessThreshold) {
        this(repository, null, null, null, catalog, Clock.systemUTC(), freshnessThreshold);
    }

    SatisfactionFunnelQueryAdapter(
            SessionRepository repository,
            SessionTurnRepository sessionTurnRepository,
            AnswerFeedbackRepository answerFeedbackRepository,
            AnswerPresentedRepository answerPresentedRepository,
            BackendMetricCatalog catalog,
            Clock clock,
            Duration freshnessThreshold) {
        this.legacyRepository = repository;
        this.sessionTurnRepository = sessionTurnRepository;
        this.answerFeedbackRepository = answerFeedbackRepository;
        this.answerPresentedRepository = answerPresentedRepository;
        this.catalog = catalog;
        this.clock = clock;
        this.freshnessThreshold = freshnessThreshold;
    }

    SatisfactionFunnelQueryAdapter(
            SessionRepository repository,
            BackendMetricCatalog catalog,
            Clock clock,
            Duration freshnessThreshold) {
        this(repository, null, null, null, catalog, clock, freshnessThreshold);
    }

    @Override
    public MetricQueryResult query(MetricQuery query) {
        if (query == null || !supports(query.metricId())) {
            return MetricQueryResult.noData(query, "answer-feedback");
        }
        MetricDataStatus directoryStatus = catalog.describe(query.metricId()).directoryDataStatus();
        if (directoryStatus != null) {
            return MetricQueryResult.empty(query, directoryStatus, "catalog");
        }
        if (query.hasResolvedSystemScope()) {
            List<String> readable = query.readableSystemKeys();
            if (readable.isEmpty()) {
                return MetricQueryResult.empty(query, MetricDataStatus.NO_DATA, "answer-feedback");
            }
            if (query.systemKey() == null && readable.size() > 1) {
                return ScopedMetricQueryResults.queryEachSystem(query, this::query);
            }
        }
        if (SessionCsatQuery.METRIC_ID.equals(query.metricId())) {
            MetricQueryResult result = SessionCsatQuery.evaluate(query,
                    legacyRepository.findAllByLastActivityBetween(query.from(), query.to()),
                    clock.instant(), catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
            return withSingleSystemState(query, result);
        }
        Instant lookbackStart = query.from().minus(Duration.ofDays(40));
        if (sessionTurnRepository == null || answerFeedbackRepository == null
                || answerPresentedRepository == null) {
            if (legacyRepository == null || !SatisfactionFunnelQuery.supports(query.metricId())) {
                return MetricQueryResult.noData(query, "answer-feedback");
            }
            List<com.observability.model.Session> sessions = query.hasResolvedSystemScope()
                    ? legacyRepository.findScopedByTimeRange(query.readableSystemKeys(), lookbackStart, query.to())
                    : legacyRepository.findAllByLastActivityBetween(lookbackStart, query.to());
            MetricQueryResult result = SatisfactionFunnelQuery.evaluate(
                    query,
                    sessions,
                    clock.instant(),
                    catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
            return withSingleSystemState(query, result);
        }
        AnswerSnapshot current = loadSnapshot(lookbackStart, query.to());
        List<AnswerPresented> scopedAnswers = filterAnswersByScope(query, current.answers());
        MetricQueryResult result = AnswerFeedbackFunnelQuery.evaluate(
                query,
                scopedAnswers,
                current.feedback(),
                clock.instant(),
                catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
        return withSingleSystemState(query, result);
    }

    public static boolean supports(String metricId) {
        return SessionCsatQuery.METRIC_ID.equals(metricId) || AnswerFeedbackFunnelQuery.supports(metricId);
    }

    private List<AnswerPresented> filterAnswersByScope(MetricQuery query, List<AnswerPresented> answers) {
        if (!query.hasResolvedSystemScope() || answers == null || answers.isEmpty()) {
            return answers;
        }
        List<String> readable = query.readableSystemKeys();
        boolean includesDemo = readable.contains(com.observability.ingest.DemoSystemRegistrar.DEMO_SYSTEM_KEY);
        if (legacyRepository == null) {
            return includesDemo ? answers : List.of();
        }
        List<String> sessionIds = answers.stream()
                .map(AnswerPresented::getSessionId)
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        java.util.Map<String, java.util.Set<String>> systemsBySession = new java.util.HashMap<>();
        if (!sessionIds.isEmpty()) {
            List<com.observability.model.Session> owners = legacyRepository.findBySessionIdIn(sessionIds);
            if (owners != null) {
                for (var session : owners) {
                    if (session != null && session.getSessionId() != null && session.getSystemKey() != null) {
                        systemsBySession
                                .computeIfAbsent(session.getSessionId(), k -> new java.util.HashSet<>())
                                .add(session.getSystemKey());
                    }
                }
            }
        }
        return answers.stream()
                .filter(answer -> {
                    if (answer == null || answer.getSessionId() == null) {
                        return false;
                    }
                    java.util.Set<String> owners = systemsBySession.get(answer.getSessionId());
                    if (owners == null || owners.isEmpty()) {
                        return includesDemo;
                    }
                    return owners.stream().anyMatch(readable::contains);
                })
                .toList();
    }

    private static MetricQueryResult withSingleSystemState(MetricQuery query, MetricQueryResult result) {
        if (query == null || !query.hasResolvedSystemScope() || query.readableSystemKeys().size() != 1) {
            return result;
        }
        return result.withSourceStates(java.util.Map.of(query.readableSystemKeys().get(0), result.status()));
    }

    private AnswerSnapshot loadSnapshot(Instant from, Instant to) {
        // Preserve the exact requested range in the local key. Frontend batch
        // windows are five-minute aligned, while direct API callers may not be.
        SnapshotKey key = new SnapshotKey(from, to);
        AnswerSnapshot current = snapshot;
        long now = clock.millis();
        if (isUsable(current, key, now)) {
            return current;
        }
        synchronized (snapshotLock) {
            current = snapshot;
            now = clock.millis();
            if (isUsable(current, key, now)) {
                return current;
            }
            List<AnswerPresented> answers = answerPresentedRepository
                    .findAllByPresentedAtBetween(from, to);
            List<AnswerFeedback> feedback = answerFeedbackRepository
                    .findAllByCreatedAtBetween(from, to);
            AnswerSnapshot loaded = new AnswerSnapshot(
                    key,
                    now,
                    answers == null ? List.of() : List.copyOf(answers),
                    feedback == null ? List.of() : List.copyOf(feedback));
            snapshot = loaded;
            return loaded;
        }
    }

    private static boolean isUsable(AnswerSnapshot current, SnapshotKey key, long now) {
        return current != null
                && current.key().equals(key)
                && now - current.loadedAtMillis() < SNAPSHOT_TTL.toMillis();
    }

    private record SnapshotKey(Instant from, Instant to) {
        private SnapshotKey {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    private record AnswerSnapshot(
            SnapshotKey key,
            long loadedAtMillis,
            List<AnswerPresented> answers,
            List<AnswerFeedback> feedback) {
    }
}
