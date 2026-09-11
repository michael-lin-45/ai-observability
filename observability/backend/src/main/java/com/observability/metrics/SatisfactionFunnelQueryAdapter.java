package com.observability.metrics;

import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

@Component("satisfactionFunnelQueryAdapter")
public class SatisfactionFunnelQueryAdapter implements MetricQueryPort {

    private final SessionRepository legacyRepository;
    private final SessionTurnRepository sessionTurnRepository;
    private final AnswerFeedbackRepository answerFeedbackRepository;
    private final AnswerPresentedRepository answerPresentedRepository;
    private final BackendMetricCatalog catalog;
    private final Clock clock;
    private final Duration freshnessThreshold;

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
        if (query == null || !AnswerFeedbackFunnelQuery.supports(query.metricId())) {
            return MetricQueryResult.noData(query, "answer-feedback");
        }
        MetricDataStatus directoryStatus = catalog.describe(query.metricId()).directoryDataStatus();
        if (directoryStatus != null) {
            return MetricQueryResult.empty(query, directoryStatus, "catalog");
        }
        Instant lookbackStart = query.from().minus(Duration.ofDays(40));
        if (sessionTurnRepository == null || answerFeedbackRepository == null
                || answerPresentedRepository == null) {
            if (legacyRepository == null || !SatisfactionFunnelQuery.supports(query.metricId())) {
                return MetricQueryResult.noData(query, "answer-feedback");
            }
            return SatisfactionFunnelQuery.evaluate(
                    query,
                    legacyRepository.findAllByLastActivityBetween(lookbackStart, query.to()),
                    clock.instant(),
                    catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
        }
        return AnswerFeedbackFunnelQuery.evaluate(
                query,
                answerPresentedRepository.findAllByPresentedAtBetween(lookbackStart, query.to()),
                answerFeedbackRepository.findAllByCreatedAtBetween(lookbackStart, query.to()),
                clock.instant(),
                catalog.freshnessThreshold(query.metricId(), freshnessThreshold));
    }
}
