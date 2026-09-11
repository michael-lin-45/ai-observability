package com.observability.metrics;

import com.observability.model.Session;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Legacy session-scoped like/dislike projection retained for compatibility
 * with old callers and historical tests. Governed QLT-021/022 production
 * queries use {@link AnswerFeedbackFunnelQuery}; session satisfaction is not
 * an answer-level substitute.
 */
@Deprecated(forRemoval = false)
public final class SatisfactionFunnelQuery {

    static final Set<String> METRIC_IDS = Set.of("QLT-021", "QLT-022");

    private SatisfactionFunnelQuery() {
    }

    public static boolean supports(String metricId) {
        return metricId != null && METRIC_IDS.contains(metricId);
    }

    public static MetricQueryResult evaluate(
            MetricQuery query,
            List<Session> sessions,
            Instant now,
            Duration freshnessThreshold) {
        if (query == null || !supports(query.metricId())) {
            return MetricQueryResult.noData(query, "satisfaction");
        }
        List<Session> safeSessions = sessions == null ? List.of() : List.copyOf(sessions);
        Duration window = parseWindow(query.window());
        List<Instant> times = evaluationTimes(query.from(), query.to(), window);
        List<MetricPoint> points = new ArrayList<>();
        for (Instant evaluationTime : times) {
            Instant windowStart = evaluationTime.minus(window);
            points.addAll(pointsAt(query.metricId(), safeSessions, windowStart, evaluationTime));
        }
        points = points.stream()
                .filter(point -> point.value() != null && Double.isFinite(point.value()))
                .sorted(Comparator.comparing(MetricPoint::timestamp)
                        .thenComparing(point -> String.valueOf(point.tags())))
                .toList();
        if (points.isEmpty()) {
            return MetricQueryResult.noData(query, "satisfaction");
        }
        Instant updatedAt = points.get(points.size() - 1).timestamp();
        long freshness = Math.max(0, Duration.between(updatedAt, now).toSeconds());
        MetricDataStatus status = freshness > freshnessThreshold.toSeconds()
                ? MetricDataStatus.STALE
                : MetricDataStatus.FRESH;
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                status, updatedAt, freshness, "satisfaction");
    }

    private static List<MetricPoint> pointsAt(
            String metricId,
            List<Session> sessions,
            Instant windowStart,
            Instant evaluationTime) {
        long satisfied = 0;
        long unsatisfied = 0;
        long rated = 0;
        for (Session session : sessions) {
            if (!inRange(lastActivity(session), windowStart, evaluationTime)) {
                continue;
            }
            String rating = normalize(session.getSatisfactionRating());
            if (rating.isEmpty()) {
                continue;
            }
            rated++;
            if ("satisfied".equals(rating)) {
                satisfied++;
            } else if ("unsatisfied".equals(rating)) {
                unsatisfied++;
            }
        }
        if (rated <= 0) {
            return List.of();
        }
        double value = "QLT-021".equals(metricId)
                ? (double) satisfied / (double) rated
                : (double) unsatisfied / (double) rated;
        return List.of(new MetricPoint(evaluationTime, value, null, null, null, null, null, Map.of()));
    }

    static Instant lastActivity(Session session) {
        if (session == null) {
            return null;
        }
        return session.getEndTime() != null ? session.getEndTime() : session.getStartTime();
    }

    private static String normalize(String rating) {
        return rating == null ? "" : rating.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean inRange(Instant createdAt, Instant windowStart, Instant evaluationTime) {
        return createdAt != null
                && createdAt.isAfter(windowStart)
                && !createdAt.isAfter(evaluationTime);
    }

    private static Duration parseWindow(String window) {
        if (window == null || window.length() < 2) {
            return Duration.ofMinutes(5);
        }
        long magnitude = Long.parseLong(window.substring(0, window.length() - 1));
        return switch (window.charAt(window.length() - 1)) {
            case 's' -> Duration.ofSeconds(magnitude);
            case 'm' -> Duration.ofMinutes(magnitude);
            case 'h' -> Duration.ofHours(magnitude);
            case 'd' -> Duration.ofDays(magnitude);
            default -> Duration.ofMinutes(5);
        };
    }

    private static List<Instant> evaluationTimes(Instant from, Instant to, Duration step) {
        List<Instant> result = new ArrayList<>();
        Instant cursor = from;
        while (!cursor.isAfter(to)) {
            result.add(cursor);
            cursor = cursor.plus(step);
        }
        return List.copyOf(result);
    }
}
