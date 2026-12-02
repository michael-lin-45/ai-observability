package com.observability.metrics;

import com.observability.model.Session;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** BUS-015 uses the latest stored rating of each terminal session, grouped by session end time. */
final class SessionCsatQuery {
    static final String METRIC_ID = "BUS-015";
    private static final String SOURCE = "session-csat";
    private static final Set<String> TERMINAL = Set.of("completed", "cancelled", "failed", "error");

    private SessionCsatQuery() {
    }

    static MetricQueryResult evaluate(MetricQuery query, List<Session> sessions, Instant now, Duration threshold) {
        if (sessions == null || !query.tags().keySet().stream().allMatch("channel"::equals)) {
            return MetricQueryResult.noData(query, SOURCE);
        }
        Map<Instant, List<Session>> buckets = new TreeMap<>();
        Duration step = BusinessEventFunnelQuery.parseWindow(query.window());
        Instant latest = null;
        String channel = query.tags().get("channel");
        for (Session session : sessions) {
            Instant end = session.getEndTime();
            String rating = session.getSatisfactionRating();
            if (end == null || end.isBefore(query.from()) || !end.isBefore(query.to())
                    || session.getSystemKey() == null || session.getProducer() == null
                    || query.hasResolvedSystemScope() && !query.readableSystemKeys().contains(session.getSystemKey())
                    || session.getStatus() == null || !TERMINAL.contains(session.getStatus())
                    || (channel != null && !channel.equals(session.getChannel()))
                    || !("satisfied".equals(rating) || "neutral".equals(rating) || "unsatisfied".equals(rating))) {
                continue;
            }
            Instant bucketEnd = query.from().plus(step.multipliedBy(Duration.between(query.from(), end).dividedBy(step) + 1));
            Instant pointTime = bucketEnd.isAfter(query.to()) ? query.to() : bucketEnd;
            buckets.computeIfAbsent(pointTime, ignored -> new ArrayList<>()).add(session);
            if (latest == null || end.isAfter(latest)) {
                latest = end;
            }
        }
        if (latest == null) {
            return MetricQueryResult.noData(query, SOURCE);
        }
        List<MetricPoint> points = buckets.entrySet().stream().map(entry -> {
            double rated = entry.getValue().size();
            double satisfied = entry.getValue().stream().filter(s -> "satisfied".equals(s.getSatisfactionRating())).count();
            return new MetricPoint(entry.getKey(), satisfied / rated, rated, satisfied, null, null, null, query.tags());
        }).toList();
        long age = Math.max(0, Duration.between(latest, now).toSeconds());
        MetricDataStatus status = age > threshold.toSeconds() ? MetricDataStatus.STALE : MetricDataStatus.FRESH;
        return new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(),
                points, status, latest, age, SOURCE);
    }
}
