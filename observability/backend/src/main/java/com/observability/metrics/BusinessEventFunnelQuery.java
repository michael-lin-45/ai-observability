package com.observability.metrics;

import com.observability.ingest.BoundInteractionService;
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
 *
 * <p>★ I-77（0919 全景审核，登记待裁决）：本类<b>不实现</b> {@code MetricQuery.tags()}
 * 维度过滤 —— 传入的切片条件不参与事件筛选，产出值永远是全口径的。禁止任何调用方
 * 以「按标签切片」的语义使用本查询（会得到"总量贴切片标签"的假切片，§5.1 / I-64 同族）。
 * 下推过滤、内存过滤还是显式抛不支持，待设计裁决后补齐；裁决前如需切片展示，只能走
 * 带真实标签的受治理序列。
 */
public final class BusinessEventFunnelQuery {

    static final Set<String> METRIC_IDS = Set.of(
            "USG-001", "USG-008", "USG-011",
            "USG-006", "USG-016", "USG-017",
            "USG-014", "USG-015",
            "BUS-002", "BUS-003", "BUS-007", "BUS-008",
            "BUS-009", "BUS-012", "BUS-017", "BUS-018", "QLT-027");

    /**
     * These definitions describe a value over the selected query period.  The
     * backend still emits one point per five-minute evaluation time so charts
     * can show progress, but each point is cumulative from query.from() to the
     * evaluation time.  Treating those points as independent rolling buckets
     * would double count UVs and make period ratios depend on the last bucket.
     */
    private static final Set<String> SELECTED_PERIOD_METRICS = Set.of(
            "USG-001", "USG-006", "USG-008", "USG-011", "USG-014", "USG-015", "USG-016", "USG-017",
            "BUS-003", "BUS-008", "BUS-009", "BUS-017", "BUS-018", "QLT-027");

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
        List<BusinessEvent> allEvents = events == null ? List.of() : List.copyOf(events);
        List<BusinessEvent> scopedEvents = allEvents;
        List<String> readable = null;
        if (query.hasResolvedSystemScope()) {
            readable = query.readableSystemKeys();
            if (readable.isEmpty()) {
                return MetricQueryResult.empty(query, MetricDataStatus.NO_DATA, "business-event");
            }
            if (query.systemKey() == null && readable.size() > 1) {
                return ScopedMetricQueryResults.queryEachSystem(
                        query, scoped -> evaluate(scoped, allEvents, now, freshnessThreshold));
            }
            List<String> allowed = readable;
            scopedEvents = allEvents.stream()
                    .filter(event -> belongsToSystems(event, allowed))
                    .toList();
        }
        boolean businessStartUsers = "BUS-009".equals(query.metricId());
        boolean businessFlowMetric = businessStartUsers
                || "BUS-018".equals(query.metricId())
                || "BUS-012".equals(query.metricId());
        if (businessFlowMetric) {
            scopedEvents = businessStartEvidence(scopedEvents);
            if (businessStartUsers) {
                boolean missingIdentity = scopedEvents.stream().anyMatch(event ->
                        "mbank_business_flow_started".equals(event.getEventType())
                                && inRange(event.getCreatedAt(), query.from(), query.to())
                                && !knownStartUser(event.getUserId()));
                if (missingIdentity) {
                    return withSingleSystemState(MetricQueryResult.noData(query, "business-event"), readable);
                }
            }
        }
        Duration window = parseWindow(query.window());
        boolean includeEnd = businessStartUsers || "BUS-017".equals(query.metricId());
        List<Instant> times = evaluationTimes(query.from(), query.to(), window, includeEnd);
        boolean selectedPeriodMetric = usesSelectedPeriod(query.metricId());
        List<ObservedPoint> observed = new ArrayList<>();
        for (Instant evaluationTime : times) {
            Instant windowStart = evaluationTime.minus(window);
            Instant metricStart = selectedPeriodMetric ? query.from() : windowStart;
            List<MetricPoint> evaluated = pointsAt(
                    query.metricId(), scopedEvents, metricStart, evaluationTime, query.from());
            if (evaluated.isEmpty()) {
                continue;
            }
            // BUS-012 is a selected-period conversion cohort. Keep its source
            // timestamp on the same period so a completion in a later 5m
            // bucket cannot make an otherwise valid cohort look empty/stale.
            Instant sourceStart = selectedPeriodMetric || "BUS-012".equals(query.metricId())
                    ? query.from() : windowStart;
            Instant sourceUpdatedAt = latestSourceTimestamp(
                    query.metricId(), scopedEvents, sourceStart, evaluationTime);
            evaluated.stream()
                    .filter(point -> point.value() != null && Double.isFinite(point.value()))
                    .map(point -> new ObservedPoint(point, sourceUpdatedAt))
                    .forEach(observed::add);
        }
        observed.sort(Comparator.comparing((ObservedPoint item) -> item.point().timestamp())
                .thenComparing(item -> String.valueOf(item.point().tags())));
        if (observed.isEmpty()) {
            return withSingleSystemState(MetricQueryResult.noData(query, "business-event"), readable);
        }
        List<MetricPoint> points = observed.stream()
                .map(ObservedPoint::point)
                .toList();
        Instant updatedAt = observed.stream()
                .map(ObservedPoint::updatedAt)
                .filter(value -> value != null)
                .max(Instant::compareTo)
                .orElse(null);
        if (updatedAt == null) {
            // A point without a source timestamp cannot honestly be called
            // fresh; fail closed instead of using the synthetic evaluation
            // bucket time as evidence.
            return withSingleSystemState(MetricQueryResult.noData(query, "business-event"), readable);
        }
        long freshness = Math.max(0, Duration.between(updatedAt, now).toSeconds());
        MetricDataStatus status = freshness > freshnessThreshold.toSeconds()
                ? MetricDataStatus.STALE
                : MetricDataStatus.FRESH;
        return withSingleSystemState(new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                status, updatedAt, freshness, "business-event"), readable);
    }

    private static boolean belongsToSystems(BusinessEvent event, List<String> readable) {
        if (event == null) {
            return false;
        }
        String systemKey = event.getSystemKey();
        if (systemKey == null || systemKey.isBlank()) {
            return false;
        }
        return readable.contains(systemKey);
    }

    private static MetricQueryResult withSingleSystemState(MetricQueryResult result, List<String> readable) {
        if (readable == null || readable.size() != 1) {
            return result;
        }
        String single = readable.get(0);
        List<MetricPoint> taggedPoints = result.points().stream()
                .map(p -> p.systemKey() != null ? p
                        : new MetricPoint(p.timestamp(), p.value(), p.count(), p.sum(),
                                p.p50(), p.p95(), p.p99(), p.tags(), single, p.sourceContract()))
                .toList();
        return new MetricQueryResult(
                result.metricId(), result.canonicalName(), result.window(), taggedPoints,
                result.status(), result.sourceUpdatedAt(), result.freshnessSeconds(), result.source(),
                result.thresholdStatus(), Map.of(single, result.status()), result.rangeSummary());
    }

    static boolean countableUser(String userId) {
        if (!knownStartUser(userId)) {
            return false;
        }
        String normalized = userId.trim().toLowerCase(Locale.ROOT);
        return !normalized.startsWith("ui-user-ephemeral") && !normalized.startsWith("test-");
    }

    private static List<MetricPoint> pointsAt(
            String metricId,
            List<BusinessEvent> events,
            Instant windowStart,
            Instant evaluationTime,
            Instant periodStart) {
        List<BusinessEvent> inWindow = events.stream()
                .filter(event -> inRange(event.getCreatedAt(), windowStart, evaluationTime))
                .toList();
        return switch (metricId) {
            case "USG-001" -> distinctUsers(inWindow, "mbank_page_view").isEmpty()
                    ? List.of()
                    : List.of(point(evaluationTime, distinctUsers(inWindow, "mbank_page_view").size(), Map.of()));
            case "USG-008" -> distinctUsers(inWindow, "mbank_page_view").isEmpty()
                    ? List.of()
                    : List.of(point(evaluationTime, firstVisitUsers(events, windowStart, evaluationTime).size(), Map.of()));
            case "USG-011" -> channelUv(inWindow, evaluationTime);
            case "USG-006" -> activationRate(evaluationTime, inWindow);
            case "USG-016" -> ratio(
                    evaluationTime,
                    countableEventCount(inWindow, "mbank_page_view"),
                    distinctUsers(inWindow, "mbank_page_view").size());
            case "USG-017" -> ratio(
                    evaluationTime,
                    distinctQuestionTurns(inWindow).size(),
                    distinctUsers(inWindow, "mbank_question_submit").size());
            case "USG-014" -> sessionCompletionRate(evaluationTime, inWindow);
            case "USG-015" -> sessionCancelRate(evaluationTime, inWindow);
            case "BUS-007" -> countIfPresent(
                    evaluationTime, countType(inWindow, "mbank_suggestion_click"), inWindow);
            case "BUS-008" -> suggestionClickRate(evaluationTime, inWindow);
            case "BUS-002" -> turnOutcomeCount(evaluationTime, inWindow, true);
            case "BUS-003" -> turnOutcomeRate(evaluationTime, inWindow);
            case "BUS-017" -> resultCardClickRate(evaluationTime, inWindow);
            case "BUS-009" -> businessStartUserCount(evaluationTime, inWindow);
            case "BUS-018" -> businessStartCount(evaluationTime, inWindow);
            // Conversion is recomputed for the selected-period cohort at each
            // point. This lets a delayed SUCCESS/ACCEPTED completion update the
            // curve instead of being lost at a five-minute boundary.
            case "BUS-012" -> businessConversionRate(
                    evaluationTime, events, periodStart, evaluationTime);
            case "QLT-027" -> refusalRate(evaluationTime, inWindow);
            default -> List.of();
        };
    }

    private static List<MetricPoint> resultCardClickRate(
            Instant timestamp, List<BusinessEvent> inWindow) {
        Map<CardExposure, Instant> impressions = new LinkedHashMap<>();
        Map<String, BusinessEvent> impressionsByEventId = new LinkedHashMap<>();
        for (BusinessEvent event : inWindow) {
            if (!"mbank_result_card_impression".equals(event.getEventType())) continue;
            CardExposure identity = cardExposureIdentity(event);
            if (identity != null) {
                impressions.merge(identity, event.getCreatedAt(),
                        (earliest, observed) -> earliest.isAfter(observed) ? observed : earliest);
                if (event.getEventId() != null && "bound".equals(event.getSource())) {
                    impressionsByEventId.put(event.getEventId(), event);
                }
            }
        }
        if (impressions.isEmpty()) {
            return List.of();
        }
        Set<CardExposure> clickedExposures = new LinkedHashSet<>();
        for (BusinessEvent event : inWindow) {
            if (!"mbank_result_card_click".equals(event.getEventType())) continue;
            CardExposure identity = cardExposureIdentity(event);
            Instant shownAt = impressions.get(identity);
            if (shownAt != null && (event.getCreatedAt().isAfter(shownAt)
                    || (event.getCreatedAt().equals(shownAt)
                        && BoundInteractionService.hasStoredSameTickSearchParent(event, impressionsByEventId::get)))) {
                clickedExposures.add(identity);
            }
        }
        return ratio(timestamp, clickedExposures.size(), impressions.size());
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

    private static List<BusinessEvent> businessStartEvidence(List<BusinessEvent> events) {
        Map<CardAttribution, List<BusinessEvent>> clicks = events.stream()
                .filter(event -> "mbank_result_card_click".equals(event.getEventType()))
                .filter(BusinessEventFunnelQuery::isBusinessCardEvidence)
                .filter(event -> event.getCreatedAt() != null)
                .collect(Collectors.groupingBy(BusinessEventFunnelQuery::cardAttribution));
        Map<String, Instant> attributedStartTimes = new LinkedHashMap<>();
        List<BusinessEvent> evidence = new ArrayList<>();
        for (BusinessEvent event : events) {
            String eventType = event.getEventType();
            if ("mbank_business_flow_started".equals(eventType) && hasAttributedStart(event, clicks)) {
                String flow = flowIdentity(event);
                if (flow != null) {
                    attributedStartTimes.merge(flow, event.getCreatedAt(),
                            (earliest, observed) -> earliest.isAfter(observed) ? observed : earliest);
                }
                evidence.add(event);
            } else if (("mbank_result_card_impression".equals(eventType)
                    || "mbank_result_card_click".equals(eventType))
                    && isBusinessCardEvidence(event)) {
                evidence.add(event);
            }
        }
        for (BusinessEvent event : events) {
            if ("mbank_business_flow_completed".equals(event.getEventType())
                    && isAttributedCompletion(event, attributedStartTimes)) {
                evidence.add(event);
            }
        }
        return List.copyOf(evidence);
    }

    private static boolean isAttributedCompletion(
            BusinessEvent event, Map<String, Instant> attributedStartTimes) {
        String flow = flowIdentity(event);
        Instant startedAt = flow == null ? null : attributedStartTimes.get(flow);
        return startedAt != null
                && event.getCreatedAt() != null
                && !event.getCreatedAt().isBefore(startedAt)
                && !event.getCreatedAt().isAfter(startedAt.plus(BUSINESS_ATTRIBUTION_WINDOW));
    }

    private static boolean hasAttributedStart(BusinessEvent start, Map<CardAttribution, List<BusinessEvent>> clicks) {
        Instant startedAt = start.getCreatedAt();
        if (startedAt == null || !present(start.getSessionId())
                || !present(start.getTurnId()) || !present(start.getSearchId()) || !present(start.getCardId())
                || !present(start.getFlowId()) || !present(start.getBusinessType())) {
            return false;
        }
        Instant earliest = startedAt.minus(BUSINESS_ATTRIBUTION_WINDOW);
        return clicks.getOrDefault(cardAttribution(start), List.of()).stream().anyMatch(click ->
                !click.getCreatedAt().isAfter(startedAt) && !click.getCreatedAt().isBefore(earliest)
                        && (!present(start.getExposureId()) || start.getExposureId().equals(click.getExposureId())));
    }

    private static boolean isBusinessCardEvidence(BusinessEvent event) {
        String type = event.getCardType();
        return present(event.getSessionId()) && cardExposureIdentity(event) != null && present(type)
                && !Set.of("account", "balance", "spec").contains(type.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean knownStartUser(String userId) {
        return present(userId) && !"unknown".equalsIgnoreCase(userId.trim()) && !"未采集".equals(userId.trim());
    }

    private static CardAttribution cardAttribution(BusinessEvent event) {
        return new CardAttribution(normalizedSystemKey(event), event.getProducer(),
                event.getSessionId().trim(), event.getSearchId().trim(), event.getCardId().trim());
    }

    private static String normalizedSystemKey(BusinessEvent event) {
        String systemKey = event.getSystemKey();
        return systemKey == null || systemKey.isBlank()
                ? com.observability.ingest.SystemResolution.UNKNOWN
                : systemKey.trim();
    }

    private record CardAttribution(
            String systemKey, String producer, String sessionId, String searchId, String cardId) { }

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
            Instant periodStart,
            Instant evaluationTime) {
        Map<String, Instant> starts = new LinkedHashMap<>();
        allEvents.stream()
                .filter(event -> "mbank_business_flow_started".equals(event.getEventType()))
                .filter(event -> inRange(event.getCreatedAt(), periodStart, evaluationTime))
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

    private static List<MetricPoint> activationRate(
            Instant timestamp, List<BusinessEvent> inWindow) {
        Set<String> visitUsers = distinctUsers(inWindow, "mbank_page_view");
        if (visitUsers.isEmpty()) {
            return List.of();
        }
        Set<String> questionUsers = distinctUsers(inWindow, "mbank_question_submit");
        questionUsers.retainAll(visitUsers);
        return ratio(timestamp, questionUsers.size(), visitUsers.size());
    }

    private static List<MetricPoint> sessionCompletionRate(
            Instant timestamp, List<BusinessEvent> inWindow) {
        Set<String> started = distinctSessions(inWindow, "mbank_session_start");
        if (started.isEmpty()) {
            return List.of();
        }
        Set<String> completed = completedSessions(inWindow);
        completed.retainAll(started);
        return ratio(timestamp, completed.size(), started.size());
    }

    private static List<MetricPoint> sessionCancelRate(
            Instant timestamp, List<BusinessEvent> inWindow) {
        Set<String> started = distinctSessions(inWindow, "mbank_session_start");
        if (started.isEmpty()) {
            return List.of();
        }
        Set<String> cancelled = cancelledSessions(inWindow);
        cancelled.retainAll(started);
        // A session that has already reached a successful completion is not
        // an aborted session, even if a later turn in the same session is
        // cancelled. Keep the two terminal cohorts mutually exclusive.
        cancelled.removeAll(completedSessions(inWindow));
        return ratio(timestamp, cancelled.size(), started.size());
    }

    /**
     * Settled-Turn Push rows exist only for the technical ledger (RUN-016 / AGT-002). They carry a
     * deterministic settlement outcome and an opaque run identity, so letting them into the business
     * outcome denominators (BUS-002/003, QLT-027) would count the same turn twice.
     */
    private static final String SETTLED_TURN_SOURCE = "settled-turn-push";

    private static boolean isBusinessTurnOutcome(BusinessEvent event) {
        return "mbank_turn_outcome".equals(event.getEventType())
                && !SETTLED_TURN_SOURCE.equals(event.getSource());
    }

    private static Map<String, BusinessEvent> latestAllTurnOutcomes(List<BusinessEvent> events) {
        Map<String, BusinessEvent> latest = new LinkedHashMap<>();
        events.stream()
                .filter(BusinessEventFunnelQuery::isBusinessTurnOutcome)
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

    /**
     * One search-result exposure, never the whole turn and never a bound account card.
     *
     * <p>BUS-017 is the search-result card click rate. Its catalog contract associates
     * {@code search_id}, {@code card_id} and {@code exposure_id}. A missing exposure
     * used to fall through to {@code turnId}, and a later fix counted a bare
     * {@code cardId}. Either way a bound balance card entered this rate. Those events
     * stay stored; they wait for their own funnel. Turn id is not an exposure.</p>
     */
    private record CardExposure(String session, String search, String exposure, String card) { }

    private static CardExposure cardExposureIdentity(BusinessEvent event) {
        String cardType = event.getCardType();
        if (cardType != null && Set.of("account", "balance", "spec")
                .contains(cardType.trim().toLowerCase(Locale.ROOT))) {
            return null;
        }
        if (!present(event.getSearchId()) || !present(event.getCardId()) || !present(event.getExposureId())) {
            return null;
        }
        String session = event.getSessionId() == null ? "" : event.getSessionId().trim();
        return new CardExposure(session, event.getSearchId().trim(),
                event.getExposureId().trim(), event.getCardId().trim());
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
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
        Set<SuggestionExposure> exposures = inWindow.stream()
                .filter(event -> "mbank_suggestion_impression".equals(event.getEventType()))
                .map(BusinessEventFunnelQuery::impressionIdentity)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (exposures.isEmpty()) {
            return List.of();
        }
        long clicks = inWindow.stream()
                .filter(event -> "mbank_suggestion_click".equals(event.getEventType()))
                .map(BusinessEventFunnelQuery::impressionIdentity)
                .filter(exposures::contains)
                .count();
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
                .filter(BusinessEventFunnelQuery::isBusinessTurnOutcome)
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

    private static SuggestionExposure impressionIdentity(BusinessEvent event) {
        String exposure = event.getExposureId();
        String anonymousEvent = exposure == null || exposure.isBlank() ? eventIdentity(event) : null;
        return new SuggestionExposure(event.getSystemKey(), event.getProducer(), event.getSessionId(),
                event.getUserId(), event.getSuggestionId(), exposure, anonymousEvent);
    }

    private record SuggestionExposure(String system, String producer, String session, String user,
                                      String suggestion, String exposure, String anonymousEvent) { }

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

    private static Instant latestSourceTimestamp(
            String metricId,
            List<BusinessEvent> events,
            Instant windowStart,
            Instant evaluationTime) {
        Set<String> sourceTypes = sourceEventTypes(metricId);
        return events.stream()
                .filter(event -> sourceTypes.contains(event.getEventType()))
                .filter(event -> inRange(event.getCreatedAt(), windowStart, evaluationTime))
                .map(BusinessEvent::getCreatedAt)
                .filter(value -> value != null)
                .max(Instant::compareTo)
                .orElse(null);
    }

    private static Set<String> sourceEventTypes(String metricId) {
        return switch (metricId) {
            case "USG-001", "USG-008", "USG-011", "USG-016" ->
                    Set.of("mbank_page_view");
            case "USG-006" ->
                    Set.of("mbank_page_view", "mbank_question_submit");
            case "USG-017" ->
                    Set.of("mbank_question_submit");
            case "USG-014" ->
                    Set.of("mbank_session_start", "mbank_session_complete", "mbank_session_interrupted");
            case "USG-015" ->
                    Set.of("mbank_session_start", "mbank_session_complete",
                            "mbank_turn_client_timing", "mbank_session_interrupted");
            case "BUS-002", "BUS-003" ->
                    Set.of("mbank_turn_outcome");
            case "BUS-007", "BUS-008" ->
                    Set.of("mbank_suggestion_click", "mbank_suggestion_impression");
            case "BUS-009", "BUS-018" ->
                    Set.of("mbank_result_card_impression", "mbank_result_card_click",
                            "mbank_business_flow_started", "mbank_business_flow_completed");
            case "BUS-012" ->
                    Set.of("mbank_business_flow_started", "mbank_business_flow_completed");
            case "BUS-017" ->
                    Set.of("mbank_result_card_impression", "mbank_result_card_click");
            case "QLT-027" ->
                    Set.of("mbank_question_submit", "mbank_turn_outcome");
            default -> Set.of();
        };
    }

    private static boolean usesSelectedPeriod(String metricId) {
        return SELECTED_PERIOD_METRICS.contains(metricId);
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

    private static Set<String> completedSessions(List<BusinessEvent> events) {
        Map<SessionTurn, Instant> stops = new LinkedHashMap<>();
        for (BusinessEvent event : events) {
            if ("mbank_session_interrupted".equals(event.getEventType()) && event.getTurnId() != null) {
                stops.merge(SessionTurn.of(event), event.getCreatedAt(),
                        (left, right) -> left.isBefore(right) ? left : right);
            }
        }
        // A backend can finish after the browser has stopped the same turn.
        return distinctSessions(events.stream()
                .filter(event -> "mbank_session_complete".equals(event.getEventType()))
                .filter(event -> {
                    Instant stopped = stops.get(SessionTurn.of(event));
                    return stopped == null || !stopped.isBefore(event.getCreatedAt());
                }).toList(), "mbank_session_complete");
    }

    private record SessionTurn(String system, String producer, String session, String turn) {
        static SessionTurn of(BusinessEvent event) {
            return new SessionTurn(event.getSystemKey(), event.getProducer(), event.getSessionId(), event.getTurnId());
        }
    }

    private static Set<String> cancelledSessions(List<BusinessEvent> events) {
        return events.stream()
                .filter(event -> "mbank_turn_client_timing".equals(event.getEventType())
                        || "mbank_session_interrupted".equals(event.getEventType()))
                .filter(event -> "cancelled".equalsIgnoreCase(event.getResult()))
                .map(BusinessEvent::getSessionId)
                .filter(sessionId -> sessionId != null && !sessionId.isBlank())
                .map(String::trim)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> distinctQuestionTurns(List<BusinessEvent> events) {
        Set<String> identities = new LinkedHashSet<>();
        int fallbackIndex = 0;
        for (BusinessEvent event : events) {
            if (!"mbank_question_submit".equals(event.getEventType())
                    || !countableUser(event.getUserId())) {
                continue;
            }
            identities.add(questionIdentity(event, fallbackIndex++));
        }
        return identities;
    }

    private static String questionIdentity(BusinessEvent event, int fallbackIndex) {
        if (event.getTurnId() != null && !event.getTurnId().isBlank()) {
            return "turn:" + event.getTurnId().trim();
        }
        if (event.getEventId() != null && !event.getEventId().isBlank()) {
            return "event:" + event.getEventId().trim();
        }
        if (event.getId() != null) {
            return "row:" + event.getId();
        }
        // Legacy producers did not always send turn_id/event_id. Keep each
        // such persisted event observable instead of collapsing all rows into
        // one synthetic "row:null" identity.
        return "question-row:" + fallbackIndex;
    }

    private static long countType(List<BusinessEvent> events, String eventType) {
        return events.stream().filter(event -> eventType.equals(event.getEventType())).count();
    }

    private static long countableEventCount(List<BusinessEvent> events, String eventType) {
        return events.stream()
                .filter(event -> eventType.equals(event.getEventType()))
                .filter(event -> countableUser(event.getUserId()))
                .count();
    }

    private static List<MetricPoint> ratio(Instant timestamp, double numerator, double denominator) {
        if (denominator <= 0 || !Double.isFinite(numerator) || !Double.isFinite(denominator)) {
            return List.of();
        }
        // count is the denominator so an all-systems view can weight each system's ratio.
        return List.of(new MetricPoint(
                timestamp, numerator / denominator, denominator, numerator, null, null, null, Map.of()));
    }

    private static MetricPoint point(Instant timestamp, double value, Map<String, String> tags) {
        return new MetricPoint(timestamp, value, null, null, null, null, null, tags);
    }

    private static boolean inRange(Instant createdAt, Instant windowStart, Instant evaluationTime) {
        return createdAt != null
                && createdAt.isAfter(windowStart)
                && !createdAt.isAfter(evaluationTime);
    }

    static Duration parseWindow(String window) {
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

    private static List<Instant> evaluationTimes(Instant from, Instant to, Duration step, boolean includeEnd) {
        List<Instant> result = new ArrayList<>();
        Instant cursor = from;
        while (!cursor.isAfter(to)) {
            result.add(cursor);
            cursor = cursor.plus(step);
        }
        if (includeEnd && !result.get(result.size() - 1).equals(to)) {
            result.add(to);
        }
        return List.copyOf(result);
    }

    private record ObservedPoint(MetricPoint point, Instant updatedAt) {
    }
}
