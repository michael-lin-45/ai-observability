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
            "USG-014", "USG-015",
            "BUS-002", "BUS-003", "BUS-007", "BUS-008",
            "BUS-009", "BUS-012", "BUS-017", "BUS-018", "QLT-027");

    private static final Duration BUSINESS_ATTRIBUTION_WINDOW = Duration.ofHours(24);
    private static final Set<String> REFUSAL_REASONS = Set.of(
            "DEPENDENCY_UNAVAILABLE", "OUT_OF_SCOPE", "UNABLE_TO_ANSWER",
            "UPSTREAM_ERROR", "REROUTE_EXHAUSTED");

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
            case "BUS-007" -> countIfPresent(
                    evaluationTime, countType(inWindow, "mbank_suggestion_click"), inWindow);
            case "BUS-008" -> suggestionClickRate(evaluationTime, inWindow);
            case "BUS-002" -> turnOutcomeCount(evaluationTime, inWindow, true);
            case "BUS-003" -> turnOutcomeRate(evaluationTime, inWindow);
            case "BUS-017" -> resultCardClickRate(evaluationTime, inWindow);
            case "BUS-009" -> businessStartUserCount(evaluationTime, inWindow);
            case "BUS-018" -> businessStartCount(evaluationTime, inWindow);
            case "BUS-012" -> businessConversionRate(
                    evaluationTime, events, windowStart, evaluationTime);
            case "QLT-027" -> refusalRate(evaluationTime, inWindow);
            default -> List.of();
        };
    }

    private static List<MetricPoint> resultCardClickRate(
            Instant timestamp, List<BusinessEvent> inWindow) {
        Set<String> impressions = inWindow.stream()
                .filter(event -> "mbank_result_card_impression".equals(event.getEventType()))
                .map(BusinessEventFunnelQuery::cardExposureIdentity)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (impressions.isEmpty()) {
            return List.of();
        }
        long clickedExposures = inWindow.stream()
                .filter(event -> "mbank_result_card_click".equals(event.getEventType()))
                .map(BusinessEventFunnelQuery::cardExposureIdentity)
                .filter(impressions::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new))
                .size();
        return ratio(timestamp, clickedExposures, impressions.size());
    }

    private static List<MetricPoint> businessStartUserCount(
            Instant timestamp, List<BusinessEvent> inWindow) {
        boolean funnelPresent = hasCardFunnelEvidence(inWindow);
        if (!funnelPresent) {
            return List.of();
        }
        long users = inWindow.stream()
                .filter(event -> "mbank_business_flow_started".equals(event.getEventType()))
                .filter(event -> countableUser(event.getUserId()))
                .map(event -> event.getUserId().trim())
                .collect(Collectors.toCollection(LinkedHashSet::new))
                .size();
        return List.of(point(timestamp, users, Map.of()));
    }

    private static List<MetricPoint> businessStartCount(
            Instant timestamp, List<BusinessEvent> inWindow) {
        if (!hasCardFunnelEvidence(inWindow)) {
            return List.of();
        }
        long starts = inWindow.stream()
                .filter(event -> "mbank_business_flow_started".equals(event.getEventType()))
                .map(BusinessEventFunnelQuery::flowIdentity)
                .filter(identity -> identity != null)
                .collect(Collectors.toCollection(LinkedHashSet::new))
                .size();
        return List.of(point(timestamp, starts, Map.of()));
    }

    private static List<MetricPoint> businessConversionRate(
            Instant timestamp,
            List<BusinessEvent> allEvents,
            Instant windowStart,
            Instant evaluationTime) {
        Map<String, Instant> starts = new LinkedHashMap<>();
        allEvents.stream()
                .filter(event -> "mbank_business_flow_started".equals(event.getEventType()))
                .filter(event -> inRange(event.getCreatedAt(), windowStart, evaluationTime))
                .sorted(Comparator.comparing(BusinessEvent::getCreatedAt))
                .forEach(event -> {
                    String flow = flowIdentity(event);
                    if (flow != null) {
                        starts.putIfAbsent(flow, event.getCreatedAt());
                    }
                });
        if (starts.isEmpty()) {
            return List.of();
        }
        Set<String> completed = allEvents.stream()
                .filter(event -> "mbank_business_flow_completed".equals(event.getEventType()))
                .filter(event -> isBusinessSuccess(event.getResult()))
                .filter(event -> event.getCreatedAt() != null && !event.getCreatedAt().isAfter(evaluationTime))
                .map(event -> {
                    String flow = flowIdentity(event);
                    Instant startedAt = flow == null ? null : starts.get(flow);
                    if (startedAt == null
                            || event.getCreatedAt().isBefore(startedAt)
                            || event.getCreatedAt().isAfter(startedAt.plus(BUSINESS_ATTRIBUTION_WINDOW))) {
                        return null;
                    }
                    return flow;
                })
                .filter(flow -> flow != null)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return ratio(timestamp, completed.size(), starts.size());
    }

    private static List<MetricPoint> refusalRate(
            Instant timestamp, List<BusinessEvent> inWindow) {
        Set<String> questions = inWindow.stream()
                .filter(event -> "mbank_question_submit".equals(event.getEventType()))
                .map(BusinessEvent::getTurnId)
                .filter(turnId -> turnId != null && !turnId.isBlank())
                .map(String::trim)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (questions.isEmpty()) {
            return List.of();
        }
        Map<String, BusinessEvent> outcomes = latestAllTurnOutcomes(inWindow);
        long refused = questions.stream()
                .map(outcomes::get)
                .filter(event -> event != null && isControlledRefusal(event))
                .count();
        return ratio(timestamp, refused, questions.size());
    }

    private static Map<String, BusinessEvent> latestAllTurnOutcomes(List<BusinessEvent> events) {
        Map<String, BusinessEvent> latest = new LinkedHashMap<>();
        events.stream()
                .filter(event -> "mbank_turn_outcome".equals(event.getEventType()))
                .filter(event -> event.getTurnId() != null && !event.getTurnId().isBlank())
                .sorted(Comparator.comparing(
                        BusinessEvent::getCreatedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .forEach(event -> latest.put(event.getTurnId().trim(), event));
        return latest;
    }

    private static boolean isControlledRefusal(BusinessEvent event) {
        if (event.getResult() == null || event.getOutcomeReason() == null) {
            return false;
        }
        String result = event.getResult().trim().toLowerCase(Locale.ROOT);
        return (result.equals("fallback") || result.equals("error"))
                && REFUSAL_REASONS.contains(event.getOutcomeReason().trim().toUpperCase(Locale.ROOT));
    }

    private static boolean hasCardFunnelEvidence(List<BusinessEvent> events) {
        return events.stream().anyMatch(event ->
                "mbank_result_card_impression".equals(event.getEventType())
                        || "mbank_result_card_click".equals(event.getEventType())
                        || "mbank_business_flow_started".equals(event.getEventType())
                        || "mbank_business_flow_completed".equals(event.getEventType()));
    }

    private static String cardExposureIdentity(BusinessEvent event) {
        if (event.getExposureId() == null || event.getExposureId().isBlank()
                || event.getCardId() == null || event.getCardId().isBlank()) {
            return eventIdentity(event);
        }
        String session = event.getSessionId() == null ? "" : event.getSessionId().trim();
        return "card:" + session + ":" + event.getExposureId().trim()
                + ":" + event.getCardId().trim();
    }

    private static String flowIdentity(BusinessEvent event) {
        if (event.getFlowId() == null || event.getFlowId().isBlank()) {
            return null;
        }
        String session = event.getSessionId() == null ? "" : event.getSessionId().trim();
        return "flow:" + session + ":" + event.getFlowId().trim();
    }

    private static boolean isBusinessSuccess(String result) {
        return "SUCCESS".equalsIgnoreCase(result) || "ACCEPTED".equalsIgnoreCase(result);
    }

    private static List<MetricPoint> countIfPresent(
            Instant timestamp, long count, List<BusinessEvent> inWindow) {
        // A visible impression is sufficient evidence that the prompt surface
        // existed; zero clicks is a valid count and must not become NO_DATA.
        return inWindow.stream().anyMatch(event ->
                        "mbank_suggestion_click".equals(event.getEventType())
                                || "mbank_suggestion_impression".equals(event.getEventType()))
                ? List.of(point(timestamp, count, Map.of()))
                : List.of();
    }

    private static List<MetricPoint> suggestionClickRate(
            Instant timestamp, List<BusinessEvent> inWindow) {
        List<BusinessEvent> impressions = inWindow.stream()
                .filter(event -> "mbank_suggestion_impression".equals(event.getEventType()))
                .toList();
        if (impressions.isEmpty()) {
            return List.of();
        }
        Set<String> exposures = impressions.stream()
                .map(BusinessEventFunnelQuery::impressionIdentity)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        long clicks = countType(inWindow, "mbank_suggestion_click");
        return ratio(timestamp, clicks, exposures.size());
    }

    private static List<MetricPoint> turnOutcomeCount(
            Instant timestamp, List<BusinessEvent> inWindow, boolean fallbackOrChitchat) {
        Map<String, BusinessEvent> outcomes = latestTurnOutcomes(inWindow);
        if (outcomes.isEmpty()) {
            return List.of();
        }
        long count = outcomes.values().stream()
                .filter(event -> !fallbackOrChitchat || isFallbackOrChitchat(event.getResult()))
                .count();
        return List.of(point(timestamp, count, Map.of()));
    }

    private static List<MetricPoint> turnOutcomeRate(
            Instant timestamp, List<BusinessEvent> inWindow) {
        Map<String, BusinessEvent> outcomes = latestTurnOutcomes(inWindow);
        if (outcomes.isEmpty()) {
            return List.of();
        }
        long numerator = outcomes.values().stream()
                .filter(event -> isFallbackOrChitchat(event.getResult()))
                .count();
        return ratio(timestamp, numerator, outcomes.size());
    }

    private static Map<String, BusinessEvent> latestTurnOutcomes(List<BusinessEvent> events) {
        Map<String, BusinessEvent> latest = new LinkedHashMap<>();
        events.stream()
                .filter(event -> "mbank_turn_outcome".equals(event.getEventType()))
                .filter(event -> isTerminalTurnResult(event.getResult()))
                .sorted(Comparator.comparing(
                        BusinessEvent::getCreatedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .forEach(event -> latest.put(eventIdentity(event), event));
        return latest;
    }

    private static boolean isTerminalTurnResult(String result) {
        if (result == null || result.isBlank()) {
            return false;
        }
        String normalized = result.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("completed")
                || normalized.equals("normal")
                || normalized.equals("fallback")
                || normalized.equals("chitchat")
                || normalized.equals("fallback_or_chitchat");
    }

    private static boolean isFallbackOrChitchat(String result) {
        if (result == null) {
            return false;
        }
        String normalized = result.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("fallback")
                || normalized.equals("chitchat")
                || normalized.equals("fallback_or_chitchat");
    }

    private static String eventIdentity(BusinessEvent event) {
        if (event.getExposureId() != null && !event.getExposureId().isBlank()) {
            return "exposure:" + event.getExposureId().trim();
        }
        if (event.getTurnId() != null && !event.getTurnId().isBlank()) {
            return "turn:" + event.getTurnId().trim();
        }
        if (event.getEventId() != null && !event.getEventId().isBlank()) {
            return "event:" + event.getEventId().trim();
        }
        return "row:" + String.valueOf(event.getId());
    }

    private static String impressionIdentity(BusinessEvent event) {
        String session = event.getSessionId() == null ? "" : event.getSessionId().trim();
        String exposure = event.getExposureId() == null ? "" : event.getExposureId().trim();
        String suggestion = event.getSuggestionId() == null ? "" : event.getSuggestionId().trim();
        if (!exposure.isEmpty()) {
            // exposure_id is only unique within a client/session. Include the
            // suggestion and session so one user's deterministic UI key cannot
            // collapse another user's exposure in the global fact table.
            return "impression:" + session + ":" + exposure + ":" + suggestion;
        }
        return eventIdentity(event);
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
