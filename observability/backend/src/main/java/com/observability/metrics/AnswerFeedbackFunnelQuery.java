package com.observability.metrics;

import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Answer-level feedback projection for QLT-021/022/023.
 *
 * <p>The projection deliberately does not read {@code Session.satisfactionRating}:
 * that field is session-scoped and remains the BUS-015 source. The denominator is
 * the client-confirmed {@code answer_presented} cohort; feedback is reduced to
 * the final state for the presented answer.</p>
 */
public final class AnswerFeedbackFunnelQuery {

    private static final String LIKE_SHARE = "QLT-031";
    static final Set<String> METRIC_IDS = Set.of("QLT-021", "QLT-022", "QLT-023", LIKE_SHARE);
    private static final Set<String> VALID_RATINGS = Set.of("satisfied", "neutral", "unsatisfied");
    private static final Set<String> FAILED_STATUSES = Set.of(
            "error", "failed", "failure", "cancelled", "canceled", "interrupted", "timeout");

    private AnswerFeedbackFunnelQuery() {
    }

    public static boolean supports(String metricId) {
        return metricId != null && METRIC_IDS.contains(metricId);
    }

    public static MetricQueryResult evaluate(
            MetricQuery query,
            List<AnswerPresented> answers,
            List<AnswerFeedback> feedback,
            Instant now,
            Duration freshnessThreshold) {
        if (query == null || !supports(query.metricId())) {
            return MetricQueryResult.noData(query, "answer-feedback");
        }

        List<AnswerPresented> safeAnswers = answers == null ? List.of() : List.copyOf(answers);
        List<AnswerFeedback> safeFeedback = feedback == null ? List.of() : List.copyOf(feedback);
        Duration window = parseWindow(query.window());
        List<Instant> times = evaluationTimes(query.from(), query.to(), window);
        boolean likeShare = LIKE_SHARE.equals(query.metricId());
        boolean selectedPeriod = "QLT-023".equals(query.metricId()) || likeShare;
        List<ObservedPoint> observed = new ArrayList<>();
        Instant bucketStart = query.from();
        for (Instant evaluationTime : times) {
            Instant answerStart = selectedPeriod ? query.from() : bucketStart;
            // Counts are assigned to the presentation bucket, using the final vote in the selected period.
            Instant feedbackEnd = selectedPeriod ? evaluationTime : query.to();
            ObservedPoint point = pointAt(query.metricId(), safeAnswers, safeFeedback,
                    answerStart, evaluationTime, feedbackEnd);
            bucketStart = evaluationTime;
            // An earlier valid ratio cannot stand in for a window with no final likes or dislikes.
            if (likeShare && point == null && evaluationTime.equals(query.to())) {
                return MetricQueryResult.noData(query, "answer-feedback");
            }
            if (point != null && point.point().value() != null
                    && Double.isFinite(point.point().value())) {
                observed.add(point);
            }
        }
        observed.sort(Comparator.comparing(item -> item.point().timestamp()));
        if (observed.isEmpty()) {
            return MetricQueryResult.noData(query, "answer-feedback");
        }

        List<MetricPoint> points = observed.stream().map(ObservedPoint::point).toList();
        Instant updatedAt = observed.stream()
                .map(ObservedPoint::updatedAt)
                .filter(value -> value != null)
                .max(Instant::compareTo)
                .orElse(null);
        Instant effectiveNow = now == null ? Instant.now() : now;
        long freshnessSeconds = updatedAt == null
                ? -1
                : Math.max(0, Duration.between(updatedAt, effectiveNow).toSeconds());
        Duration threshold = freshnessThreshold == null || freshnessThreshold.isNegative()
                ? Duration.ZERO
                : freshnessThreshold;
        MetricDataStatus status = freshnessSeconds >= 0 && freshnessSeconds > threshold.toSeconds()
                ? MetricDataStatus.STALE
                : MetricDataStatus.FRESH;
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                status, updatedAt, freshnessSeconds, "answer-feedback");
    }

    private static ObservedPoint pointAt(
            String metricId,
            List<AnswerPresented> answers,
            List<AnswerFeedback> feedback,
            Instant answerStart,
            Instant evaluationTime,
            Instant feedbackEnd) {
        Map<String, AnswerPresented> eligibleAnswers = new LinkedHashMap<>();
        for (AnswerPresented answer : answers) {
            if (!isAnswer(answer) || !inRange(answer.getPresentedAt(), answerStart, evaluationTime)) {
                continue;
            }
            String sessionId = normalizeId(answer.getSessionId());
            String answerId = normalizeId(answer.getAnswerId());
            if (sessionId.isEmpty() || answerId.isEmpty()) {
                continue;
            }
            eligibleAnswers.merge(
                    answerKey(answer), answer, AnswerFeedbackFunnelQuery::latestPresented);
        }

        if (eligibleAnswers.isEmpty()) {
            return null;
        }

        // Keep the latest row for the answer/user pair. The database uniqueness
        // constraint enforces this for writes; the in-memory projection also
        // remains correct for legacy duplicate rows and imported seed data.
        Map<String, AnswerFeedback> latestFeedback = new LinkedHashMap<>();
        for (AnswerFeedback row : feedback) {
            Instant feedbackAt = feedbackTimestamp(row);
            if (feedbackAt == null || feedbackAt.isAfter(feedbackEnd)) {
                continue;
            }
            String sessionId = normalizeId(row.getSessionId());
            String answerId = normalizeId(row.getAnswerId());
            String userHash = normalizeId(row.getUserIdHash());
            String rating = normalizeRating(row.getRating());
            if (sessionId.isEmpty() || answerId.isEmpty() || userHash.isEmpty()
                    || !VALID_RATINGS.contains(rating)) {
                continue;
            }
            AnswerPresented presented = eligibleAnswers.get(sessionId + "|" + answerId);
            if (presented == null || feedbackAt.isBefore(presented.getPresentedAt())
                    || !userHash.equals(normalizeId(presented.getUserIdHash()))) {
                continue;
            }
            String dedupeKey = sessionId + "|" + answerId + "|" + userHash;
            latestFeedback.merge(dedupeKey, row, AnswerFeedbackFunnelQuery::latestFeedback);
        }

        Map<String, AnswerFeedback> feedbackByAnswer = new LinkedHashMap<>();
        for (AnswerFeedback row : latestFeedback.values()) {
            String key = normalizeId(row.getSessionId()) + "|" + normalizeId(row.getAnswerId());
            feedbackByAnswer.merge(key, row, AnswerFeedbackFunnelQuery::latestFeedback);
        }

        long likes = feedbackByAnswer.values().stream()
                .filter(row -> "satisfied".equals(normalizeRating(row.getRating()))).count();
        long dislikes = feedbackByAnswer.values().stream()
                .filter(row -> "unsatisfied".equals(normalizeRating(row.getRating()))).count();
        long votes = likes + dislikes;
        if (LIKE_SHARE.equals(metricId) && votes == 0) return null;
        double value = switch (metricId) {
            case "QLT-023" -> (double) votes / eligibleAnswers.size();
            case LIKE_SHARE -> (double) likes / votes;
            case "QLT-021" -> likes;
            default -> dislikes;
        };
        Double count = null;
        Double sum = null;
        if (LIKE_SHARE.equals(metricId)) {
            count = (double) votes;
            sum = (double) likes;
        } else if ("QLT-023".equals(metricId)) {
            count = (double) eligibleAnswers.size();
        }
        Instant updatedAt = LIKE_SHARE.equals(metricId)
                ? latestSourceTimestamp(List.of(), feedbackByAnswer.values().stream()
                    .filter(AnswerFeedbackFunnelQuery::observesLikeShare).toList())
                : latestSourceTimestamp(eligibleAnswers.values(), latestFeedback.values());
        return new ObservedPoint(
                new MetricPoint(evaluationTime, value, count, sum, null, null, null, Map.of()),
                updatedAt);
    }

    private static boolean observesLikeShare(AnswerFeedback feedback) {
        // An initial neutral does not enter the ratio. A newer neutral update can remove a vote.
        return !"neutral".equals(normalizeRating(feedback.getRating()))
                || (feedback.getCreatedAt() != null && feedback.getUpdatedAt() != null
                    && feedback.getUpdatedAt().isAfter(feedback.getCreatedAt()));
    }

    private static Instant latestSourceTimestamp(
            Iterable<AnswerPresented> answers,
            Iterable<AnswerFeedback> feedback) {
        Instant latest = null;
        for (AnswerPresented answer : answers) {
            latest = latest(latest, answer == null ? null : answer.getPresentedAt());
        }
        for (AnswerFeedback row : feedback) {
            latest = latest(latest, feedbackTimestamp(row));
        }
        return latest;
    }

    private static AnswerFeedback latestFeedback(AnswerFeedback left, AnswerFeedback right) {
        Instant leftAt = feedbackTimestamp(left);
        Instant rightAt = feedbackTimestamp(right);
        return leftAt == null || (rightAt != null && rightAt.isAfter(leftAt)) ? right : left;
    }

    private static AnswerPresented latestPresented(AnswerPresented left, AnswerPresented right) {
        Integer leftVersion = left.getPresentationVersion();
        Integer rightVersion = right.getPresentationVersion();
        if (leftVersion != null || rightVersion != null) {
            int leftValue = leftVersion == null ? 0 : leftVersion;
            int rightValue = rightVersion == null ? 0 : rightVersion;
            if (leftValue != rightValue) {
                return rightValue > leftValue ? right : left;
            }
        }
        Instant leftAt = left.getPresentedAt();
        Instant rightAt = right.getPresentedAt();
        return leftAt == null || (rightAt != null && rightAt.isAfter(leftAt)) ? right : left;
    }

    private static Instant feedbackTimestamp(AnswerFeedback row) {
        if (row == null) {
            return null;
        }
        return row.getUpdatedAt() != null ? row.getUpdatedAt() : row.getCreatedAt();
    }

    private static Instant latest(Instant left, Instant right) {
        if (left == null) {
            return right;
        }
        if (right == null) {
            return left;
        }
        return right.isAfter(left) ? right : left;
    }

    private static boolean isAnswer(AnswerPresented answer) {
        if (answer == null || normalizeId(answer.getSessionId()).isEmpty()
                || normalizeId(answer.getAnswerId()).isEmpty() || answer.getPresentedAt() == null
                || normalizeId(answer.getUserIdHash()).isEmpty()) {
            return false;
        }
        String status = normalizeRating(answer.getAnswerStatus());
        return status.isEmpty() || !FAILED_STATUSES.contains(status);
    }

    private static String answerKey(AnswerPresented answer) {
        String sessionId = normalizeId(answer.getSessionId());
        return sessionId + "|" + normalizeId(answer.getAnswerId());
    }

    private static String normalizeId(String value) {
        return value == null ? "" : value.trim();
    }

    private static String normalizeRating(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean inRange(Instant value, Instant windowStart, Instant evaluationTime) {
        return value != null && value.isAfter(windowStart) && !value.isAfter(evaluationTime);
    }

    private static Duration parseWindow(String window) {
        if (window == null || window.length() < 2) {
            return Duration.ofMinutes(5);
        }
        try {
            long magnitude = Long.parseLong(window.substring(0, window.length() - 1));
            if (magnitude <= 0) {
                return Duration.ofMinutes(5);
            }
            return switch (window.charAt(window.length() - 1)) {
                case 's' -> Duration.ofSeconds(magnitude);
                case 'm' -> Duration.ofMinutes(magnitude);
                case 'h' -> Duration.ofHours(magnitude);
                case 'd' -> Duration.ofDays(magnitude);
                default -> Duration.ofMinutes(5);
            };
        } catch (NumberFormatException ignored) {
            return Duration.ofMinutes(5);
        }
    }

    private static List<Instant> evaluationTimes(Instant from, Instant to, Duration step) {
        List<Instant> result = new ArrayList<>();
        Instant cursor = from.plus(step);
        while (cursor.isBefore(to)) {
            result.add(cursor);
            cursor = cursor.plus(step);
        }
        result.add(to);
        return List.copyOf(result);
    }

    private record ObservedPoint(MetricPoint point, Instant updatedAt) {
    }
}
