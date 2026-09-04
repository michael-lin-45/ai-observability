package com.observability.metrics;

import com.observability.model.BusinessEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Windowed distinct-count / funnel facts from persisted mobile business events.
 * Test, ephemeral and blank user ids are excluded from UV-style numerators.
 */
public final class BusinessEventFunnelQuery {

    static final Set<String> METRIC_IDS = Set.of(
            "USG-001", "USG-008", "USG-011",
            "USG-006", "USG-016", "USG-017",
            "USG-014", "USG-015");

    private BusinessEventFunnelQuery() {
    }

    public static boolean supports(String metricId) {
        return metricId != null && METRIC_IDS.contains(metricId);
    }

    public static MetricQueryResult evaluate(
            MetricQuery query,
            List<BusinessEvent> events,
            Instant now,
            Duration freshnessThreshold) {
        if (query == null || !supports(query.metricId())) {
            return MetricQueryResult.noData(query, "business-event");
        }
        List<BusinessEvent> safeEvents = events == null ? List.of() : List.copyOf(events);
        Duration window = parseWindow(query.window());
        List<Instant> times = evaluationTimes(query.from(), query.to(), window);
        List<MetricPoint> points = new ArrayList<>();
        for (Instant evaluationTime : times) {
            Instant windowStart = evaluationTime.minus(window);
            points.addAll(pointsAt(query.metricId(), safeEvents, windowStart, evaluationTime));
        }
        points = points.stream()
                .filter(point -> point.value() != null && Double.isFinite(point.value()))
                .sorted(Comparator.comparing(MetricPoint::timestamp)
                        .thenComparing(point -> String.valueOf(point.tags())))
                .toList();
        if (points.isEmpty()) {
            return MetricQueryResult.noData(query, "business-event");
        }
        Instant updatedAt = points.get(points.size() - 1).timestamp();
        long freshness = Math.max(0, Duration.between(updatedAt, now).toSeconds());
        MetricDataStatus status = freshness > freshnessThreshold.toSeconds()
                ? MetricDataStatus.STALE
                : MetricDataStatus.FRESH;
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                status, updatedAt, freshness, "business-event");
    }

    static boolean countableUser(String userId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        String normalized = userId.trim().toLowerCase(Locale.ROOT);
        return !normalized.startsWith("ui-user-ephemeral")
                && !normalized.startsWith("test-")
                && !normalized.equals("unknown")
                && !normalized.equals("未采集");
    }

    private static List<MetricPoint> pointsAt(
            String metricId,
            List<BusinessEvent> events,
            Instant windowStart,
            Instant evaluationTime) {
        List<BusinessEvent> inWindow = events.stream()
                .filter(event -> inRange(event.getCreatedAt(), windowStart, evaluationTime))
                .toList();
        return switch (metricId) {
            case "USG-001" -> List.of(point(evaluationTime, distinctUsers(inWindow, "mbank_page_view").size(), Map.of()));
            case "USG-008" -> List.of(point(evaluationTime, firstVisitUsers(events, windowStart, evaluationTime).size(), Map.of()));
            case "USG-011" -> channelUv(inWindow, evaluationTime);
            case "USG-006" -> ratio(
                    evaluationTime,
                    distinctUsers(inWindow, "mbank_question_submit").size(),
                    distinctUsers(inWindow, "mbank_page_view").size());
            case "USG-016" -> ratio(
                    evaluationTime,
                    countType(inWindow, "mbank_page_view"),
                    distinctUsers(inWindow, "mbank_page_view").size());
            case "USG-017" -> ratio(
                    evaluationTime,
                    countType(inWindow, "mbank_question_submit"),
                    distinctUsers(inWindow, "mbank_question_submit").size());
            case "USG-014" -> ratio(
                    evaluationTime,
                    distinctSessions(inWindow, "mbank_session_complete").size(),
                    distinctSessions(inWindow, "mbank_session_start").size());
            case "USG-015" -> ratio(
                    evaluationTime,
                    cancelledSessions(inWindow).size(),
                    distinctSessions(inWindow, "mbank_session_start").size());
            default -> List.of();
        };
    }

    private static List<MetricPoint> channelUv(List<BusinessEvent> inWindow, Instant evaluationTime) {
        Map<String, Set<String>> byChannel = new LinkedHashMap<>();
        for (BusinessEvent event : inWindow) {
            if (!"mbank_page_view".equals(event.getEventType()) || !countableUser(event.getUserId())) {
                continue;
            }
            String channel = event.getChannel() == null || event.getChannel().isBlank()
                    ? "app"
                    : event.getChannel().trim();
            byChannel.computeIfAbsent(channel, ignored -> new LinkedHashSet<>()).add(event.getUserId().trim());
        }
        List<MetricPoint> points = new ArrayList<>();
        byChannel.forEach((channel, users) ->
                points.add(point(evaluationTime, users.size(), Map.of("channel", channel))));
        return points;
    }

    private static Set<String> firstVisitUsers(
            List<BusinessEvent> allEvents,
            Instant windowStart,
            Instant evaluationTime) {
        Map<String, Instant> firstSeen = new LinkedHashMap<>();
        allEvents.stream()
                .filter(event -> "mbank_page_view".equals(event.getEventType()))
                .filter(event -> countableUser(event.getUserId()))
                .filter(event -> event.getCreatedAt() != null && !event.getCreatedAt().isAfter(evaluationTime))
                .sorted(Comparator.comparing(BusinessEvent::getCreatedAt))
                .forEach(event -> firstSeen.putIfAbsent(event.getUserId().trim(), event.getCreatedAt()));
        return firstSeen.entrySet().stream()
                .filter(entry -> inRange(entry.getValue(), windowStart, evaluationTime))
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> distinctUsers(List<BusinessEvent> events, String eventType) {
        return events.stream()
                .filter(event -> eventType.equals(event.getEventType()))
                .filter(event -> countableUser(event.getUserId()))
                .map(event -> event.getUserId().trim())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> distinctSessions(List<BusinessEvent> events, String eventType) {
        return events.stream()
                .filter(event -> eventType.equals(event.getEventType()))
                .map(BusinessEvent::getSessionId)
                .filter(sessionId -> sessionId != null && !sessionId.isBlank())
                .map(String::trim)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> cancelledSessions(List<BusinessEvent> events) {
        return events.stream()
                .filter(event -> "mbank_turn_client_timing".equals(event.getEventType()))
                .filter(event -> "cancelled".equalsIgnoreCase(event.getResult()))
                .map(BusinessEvent::getSessionId)
                .filter(sessionId -> sessionId != null && !sessionId.isBlank())
                .map(String::trim)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static long countType(List<BusinessEvent> events, String eventType) {
        return events.stream().filter(event -> eventType.equals(event.getEventType())).count();
    }

    private static List<MetricPoint> ratio(Instant timestamp, double numerator, double denominator) {
        if (denominator <= 0) {
            return List.of();
        }
        return List.of(point(timestamp, numerator / denominator, Map.of()));
    }

    private static MetricPoint point(Instant timestamp, double value, Map<String, String> tags) {
        return new MetricPoint(timestamp, value, null, null, null, null, null, tags);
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
