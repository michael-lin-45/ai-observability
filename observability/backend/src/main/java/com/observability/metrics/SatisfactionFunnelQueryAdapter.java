package com.observability.metrics;

import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerFeedbackRevision;
import com.observability.model.AnswerPresented;
import com.observability.model.Session;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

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

    @Value("#{environment.matchesProfiles('m3-dify')}")
    private boolean directRead;

    @Autowired(required=false)
    private com.observability.m3.M3DualProjection dual;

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
        if (SessionCsatQuery.supports(query.metricId())) {
            MetricQueryResult result = SessionCsatQuery.evaluate(query,
                    legacyRepository.findAllByLastActivityBetween(query.from(), query.to()),
                    clock.instant(), catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
            return withSingleSystemState(query, result);
        }
        if (dual != null) {
            return withSingleSystemState(query, dual.query(query,clock.instant(),
                    catalog.freshnessThreshold(query.metricId(),freshnessThreshold)));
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
        // Only the isolated projection above resolves every contributing answer to a unique
        // readable session owner. Keep the normal point-level scope validator in the read path.
        if (directRead && query.hasResolvedSystemScope() && query.readableSystemKeys().size() == 1
                && !scopedAnswers.isEmpty() && !result.points().isEmpty()) {
            String owner = query.readableSystemKeys().get(0);
            var points = result.points().stream().map(p ->
                    ScopedMetricQueryResults.extractSystemKey(p) != null ? p :
                    new MetricPoint(p.timestamp(), p.value(), p.count(), p.sum(), p.p50(), p.p95(), p.p99(),
                            p.tags(), owner, p.sourceContract())).toList();
            result = new MetricQueryResult(result.metricId(), result.canonicalName(), result.window(), points,
                    result.status(), result.sourceUpdatedAt(), result.freshnessSeconds(), result.source(),
                    result.thresholdStatus(), result.sourceStates(), result.rangeSummary());
        }
        return withSingleSystemState(query, result);
    }

    public static boolean supports(String metricId) {
        return SessionCsatQuery.supports(metricId) || AnswerFeedbackFunnelQuery.supports(metricId);
    }

    private List<AnswerPresented> filterAnswersByScope(MetricQuery query, List<AnswerPresented> answers) {
        if (!query.hasResolvedSystemScope() || answers == null || answers.isEmpty()) {
            return answers;
        }
        List<String> readable = query.readableSystemKeys();
        if (legacyRepository == null) {
            return List.of();
        }
        List<String> sessionIds = answers.stream()
                .filter(Objects::nonNull)
                .map(AnswerPresented::getSessionId)
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        if (sessionIds.isEmpty()) return List.of();
        List<Session> owners = legacyRepository.findBySessionIdIn(sessionIds);
        if (owners == null || owners.isEmpty()) return List.of();
        Map<String, List<Session>> ownersBySession = owners.stream()
                .filter(owner -> owner != null && owner.getSessionId() != null)
                .collect(Collectors.groupingBy(Session::getSessionId));

        // A bare answer session key is safe to project only when it resolves to one session identity.
        // Resolve against all owners before applying the caller's system filter.
        return answers.stream()
                .filter(Objects::nonNull)
                .filter(answer -> hasUniqueReadableOwner(ownersBySession.get(answer.getSessionId()), readable))
                .toList();
    }

    private static boolean hasUniqueReadableOwner(List<Session> owners, List<String> readable) {
        if (owners == null || owners.size() != 1) return false;
        Session owner = owners.get(0);
        return owner.getSystemKey() != null && owner.getProducer() != null && !owner.getProducer().isBlank()
                && readable.contains(owner.getSystemKey());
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
            List<AnswerFeedback> versions = new ArrayList<>(feedback);
            // Read live rows first. A concurrent update can add a duplicate prior version,
            // which the projection deduplicates, while keeping the earlier snapshot complete.
            answerFeedbackRepository.findRevisionsForFeedbackCreatedBetween(from, to).stream()
                    .map(AnswerFeedbackRevision::asFeedback).forEach(versions::add);
            AnswerSnapshot loaded = new AnswerSnapshot(
                    key,
                    now,
                    answers == null ? List.of() : List.copyOf(answers),
                    List.copyOf(versions));
            if (!directRead) snapshot = loaded;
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
