package com.observability.insight;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.BusinessResultProjectionValidator;
import com.observability.model.BusinessEvent;
import com.observability.model.SpanEntity;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.session.SessionFactEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Authorized persisted activity. These observations are separate from directory metric judgments. */
@Service
final class InsightActivity {
    private static final Logger LOG = LoggerFactory.getLogger(InsightActivity.class);
    private static final int READ_LIMIT = 10_000;
    private static final int RECEIPT_READ_LIMIT = 1_000;
    private static final int FAILED_TRACE_LIMIT = 5;
    private static final int TRACE_BATCH_SIZE = 250;
    private static final Set<String> KINDS = Set.of("RAG", "TOOL", "SKILL", "MCP");
    private final SessionRepository sessions;
    private final SpanRepository spans;
    private final ObjectMapper mapper;
    private final BusinessEventRepository events;
    private final SessionTurnRepository turns;
    private final SessionFactEventRepository facts;

    InsightActivity(SessionRepository sessions, SpanRepository spans, ObjectMapper mapper) {
        this(sessions, spans, mapper, null, null, null);
    }

    @Autowired
    InsightActivity(SessionRepository sessions, SpanRepository spans, ObjectMapper mapper,
                    BusinessEventRepository events, SessionTurnRepository turns, SessionFactEventRepository facts) {
        this.sessions = sessions;
        this.spans = spans;
        this.mapper = mapper;
        this.events = events;
        this.turns = turns;
        this.facts = facts;
    }

    Map<String, Object> read(InsightWindow window, List<String> systems, Map<String, Object> observations) {
        if (systems.isEmpty()) return observations;
        Map<String, Object> output = new LinkedHashMap<>(observations);
        try {
            List<Cohort> cohort = sessions.insightSessionActivity(systems, window.from(), window.to()).stream()
                    .map(row -> new Cohort((String) row[0], count(row[1]), count(row[2]), count(row[3]), count(row[4])))
                    .toList();
            section(output, "funnel").put("cohort", cohort);
            long entered = cohort.stream().mapToLong(Cohort::entered).sum();
            long incomplete = entered - cohort.stream().mapToLong(Cohort::completed).sum();
            if (entered > 0 && incomplete <= READ_LIMIT) {
                List<Object[]> profile = incomplete == 0 ? List.of() : sessions.insightIncompleteReplyProfile(
                        systems, window.from(), window.to(), PageRequest.of(0, READ_LIMIT + 1));
                if (profile.size() == incomplete) {
                    section(output, "funnel").put("incompleteReplies", incompleteReplies(entered, profile));
                }
            }
        } catch (RuntimeException failure) {
            LOG.warn("Insight session cohort query failed", failure);
        }
        if (events != null) {
            try {
                var turns = events.insightTurnResults(systems, window.from(), window.to(), PageRequest.of(0, READ_LIMIT + 1));
                if (turns.size() <= READ_LIMIT) {
                    Long fallback = fallbackAnswers(turns);
                    if (fallback != null) section(output, "satisfaction").put("fallbackAnswers", fallback);
                }
            } catch (RuntimeException failure) {
                LOG.warn("Insight turn result query failed", failure);
            }
            try {
                List<PageTraffic> traffic = events.insightPageViews(systems, window.from(), window.to()).stream()
                        .map(row -> new PageTraffic((String) row[0], (String) row[1], count(row[2]),
                                count(row[3]) == 0 ? null : count(row[3])))
                        .toList();
                section(output, "funnel").put("traffic", traffic);
            } catch (RuntimeException failure) {
                LOG.warn("Insight page activity query failed", failure);
            }
            try {
                var purchaseEvents = events.insightPurchaseEvents(systems, window.from(), window.to(),
                        PageRequest.of(0, READ_LIMIT + 1));
                if (purchaseEvents.size() <= READ_LIMIT) {
                    InsightPurchaseFunnel.Counts counts = InsightPurchaseFunnel.count(purchaseEvents);
                    section(output, "funnel").put("wealthPurchase", counts);
                    if (counts.impressions() == 0) {
                        // A zero in a short window must say whether product exposure exists just
                        // outside it; otherwise the reader cannot tell "no recommendations" from
                        // "wrong time range".
                        Map<String, Object> nearby = nearbyPurchaseActivity(systems, window);
                        if (nearby != null) section(output, "funnel").put("wealthPurchaseNearby", nearby);
                    }
                }
            } catch (RuntimeException failure) {
                LOG.warn("Insight purchase funnel query failed", failure);
            }
        }
        if (turns != null) {
            List<IntentActivity> routes = null;
            try {
                routes = turns.insightIntentObservations(systems, window.from(), window.to()).stream()
                        .map(row -> new IntentActivity((String) row[0], (String) row[1], count(row[2]), count(row[3]),
                                row[4] instanceof Number average ? average.doubleValue() : null))
                        .toList();
                section(output, "accuracy").put("routes", routes);
            } catch (RuntimeException failure) {
                LOG.warn("Insight intent activity query failed", failure);
            }
            if (routes != null) {
                try {
                    List<AgentIntentActivity> agentRoutes = routeAgents(systems, window, routes);
                    if (agentRoutes != null) section(output, "accuracy").put("agentRoutes", agentRoutes);
                } catch (RuntimeException failure) {
                    LOG.warn("Insight route agent query failed", failure);
                }
            }
        }
        if (facts != null) {
            try {
                var candidates = facts.insightReceiptCandidates(systems, window.from(), window.to(),
                        PageRequest.of(0, RECEIPT_READ_LIMIT + 1));
                if (candidates.size() <= RECEIPT_READ_LIMIT) {
                    section(output, "funnel").put("demoReceipts", countDemoReceipts(candidates));
                }
            } catch (RuntimeException failure) {
                LOG.warn("Insight demo receipt query failed", failure);
            }
        }
        try {
            var durations = sessions.insightSessionDurations(systems, window.from(), window.to(),
                    PageRequest.of(0, READ_LIMIT + 1));
            if (!durations.isEmpty() && durations.size() <= READ_LIMIT) {
                long p90 = count(durations.get(durations.size() - (int) Math.ceil(durations.size() * 0.9))[4]);
                List<SlowSession> slow = durations.stream().filter(row -> count(row[4]) > 3000).limit(10)
                        .map(row -> new SlowSession((String) row[0], (String) row[1], (String) row[2],
                                ((java.time.Instant) row[3]).toString(), count(row[4]),
                                row[5] instanceof Number n ? n.intValue() : null))
                        .toList();
                section(output, "diagnosis").put("sessionLatency", new SessionLatency(durations.size(), p90, slow));
            }
        } catch (RuntimeException failure) {
            LOG.warn("Insight session latency query failed", failure);
        }
        try {
            List<SpanEntity> candidates = spans.insightInvocationCandidates(systems, window.from(), window.to(),
                    PageRequest.of(0, READ_LIMIT + 1));
            if (candidates.size() <= READ_LIMIT) section(output, "external").putAll(aggregate(candidates));
        } catch (RuntimeException failure) {
            LOG.warn("Insight invocation query failed", failure);
        }
        supplementTokenTrendFromSpans(output, window, systems);
        return output;
    }

    /**
     * 当受治理 5m 指标桶里的 Token 趋势为空或全为 0 时，从同窗真实 LLM Span 按 5 分钟桶补充输入/输出 Token 趋势，
     * 避免出现「上方模型用量 20 万 Token、下方趋势图全 0」的割裂。
     */
    @SuppressWarnings("unchecked")
    private void supplementTokenTrendFromSpans(Map<String, Object> output, InsightWindow window, List<String> systems) {
        if (spans == null || systems == null || systems.isEmpty()) return;
        try {
            Map<String, Object> tokenSection = section(output, "token");
            Object rawTrend = tokenSection.get("trend");
            List<InsightObservations.Series> existing = rawTrend instanceof List<?> list
                    ? list.stream().filter(InsightObservations.Series.class::isInstance)
                            .map(InsightObservations.Series.class::cast).toList()
                    : List.of();
            Set<String> systemsWithNonZero = new LinkedHashSet<>();
            for (InsightObservations.Series s : existing) {
                if (s.points() != null && s.points().stream().anyMatch(p -> p.value() > 0)) {
                    systemsWithNonZero.add(s.system());
                }
            }
            List<String> missingSystems = systems.stream().filter(s -> !systemsWithNonZero.contains(s)).toList();
            if (missingSystems.isEmpty()) return;
            List<SpanEntity> windowSpans = spans.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(
                    missingSystems, window.from(), window.to());
            if (windowSpans == null || windowSpans.isEmpty()) return;
            Map<List<String>, Map<String, Double>> buckets = new LinkedHashMap<>();
            for (SpanEntity span : windowSpans) {
                if (span.getStartTime() == null || !span.getStartTime().isBefore(window.to())) continue;
                JsonNode attrs = attributes(span.getAttributes());
                if (attrs == null || attrs.isEmpty()) continue;
                if (com.observability.service.AuxModelSummaryService.isAuxModelSpan(attrs)) continue;
                double inTok = positiveToken(attrs, "gen_ai.usage.input_tokens", "ai.token.input");
                double outTok = positiveToken(attrs, "gen_ai.usage.output_tokens", "ai.token.output");
                if (inTok <= 0 && outTok <= 0) continue;
                String model = firstText(attrs, "gen_ai.request.model", "gen_ai.response.model", "model.name", "model");
                String bucketAt = InsightWindow.floorToStep(span.getStartTime()).toString();
                String sys = span.getSystemKey();
                if (inTok > 0) {
                    buckets.computeIfAbsent(List.of("RUN-011", sys, model == null ? "" : model), k -> new java.util.TreeMap<>())
                            .merge(bucketAt, inTok, Double::sum);
                }
                if (outTok > 0) {
                    buckets.computeIfAbsent(List.of("RUN-012", sys, model == null ? "" : model), k -> new java.util.TreeMap<>())
                            .merge(bucketAt, outTok, Double::sum);
                }
                if (inTok + outTok > 0) {
                    buckets.computeIfAbsent(List.of("RUN-014", sys, model == null ? "" : model), k -> new java.util.TreeMap<>())
                            .merge(bucketAt, inTok + outTok, Double::sum);
                }
            }
            if (buckets.isEmpty()) return;
            List<InsightObservations.Series> merged = new ArrayList<>();
            for (InsightObservations.Series s : existing) {
                if (systemsWithNonZero.contains(s.system())) merged.add(s);
            }
            for (var entry : buckets.entrySet()) {
                List<String> key = entry.getKey();
                String model = key.get(2).isEmpty() ? null : key.get(2);
                List<InsightObservations.Sample> pts = entry.getValue().entrySet().stream()
                        .map(e -> new InsightObservations.Sample(e.getKey(), e.getValue())).toList();
                merged.add(new InsightObservations.Series(key.get(0), key.get(1), model, Map.of(), pts));
            }
            tokenSection.put("trend", merged);
        } catch (RuntimeException failure) {
            LOG.warn("Insight span token trend fallback failed", failure);
        }
    }

    private static double positiveToken(JsonNode attrs, String... keys) {
        for (String key : keys) {
            JsonNode node = attrs.get(key);
            if (node != null && !node.isNull()) {
                double val = node.isNumber() ? node.asDouble() : parseFinite(node.asText(""));
                if (Double.isFinite(val) && val > 0) return val;
            }
        }
        return 0;
    }

    private static double parseFinite(String text) {
        if (text == null || text.isBlank()) return 0;
        try { return Double.parseDouble(text.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private static String firstText(JsonNode attrs, String... keys) {
        for (String key : keys) {
            JsonNode node = attrs.get(key);
            if (node != null && node.isValueNode() && !node.isNull()) {
                String v = node.asText("").trim();
                if (!v.isEmpty()) return v;
            }
        }
        return null;
    }

    /**
     * Trailing 24h reference for an empty purchase funnel. It is only read when the selected
     * window is shorter than 24h and holds no product exposure; {@code null} means the window
     * already covers 24h or the trailing day is empty too.
     */
    private Map<String, Object> nearbyPurchaseActivity(List<String> systems, InsightWindow window) {
        Instant trailingFrom = window.to().minusSeconds(24 * 60 * 60);
        if (!window.from().isAfter(trailingFrom)) return null;
        List<BusinessEvent> wider = events.insightPurchaseEvents(systems, trailingFrom, window.to(),
                PageRequest.of(0, READ_LIMIT + 1));
        if (wider.size() > READ_LIMIT) return null;
        InsightPurchaseFunnel.Counts counts = InsightPurchaseFunnel.count(wider);
        if (counts.impressions() == 0) return null;
        Map<String, Object> nearby = new LinkedHashMap<>();
        nearby.put("hours", 24);
        nearby.put("impressions", counts.impressions());
        nearby.put("clicks", counts.clicks());
        nearby.put("succeeded", counts.succeeded());
        nearby.put("lastImpressionAt", InsightPurchaseFunnel.lastImpression(wider).toString());
        return nearby;
    }

    private List<AgentIntentActivity> routeAgents(List<String> systems, InsightWindow window,
                                                  List<IntentActivity> routes) {
        long total = routes.stream().mapToLong(IntentActivity::turns).sum();
        if (total == 0 || total > READ_LIMIT) return null;
        var candidates = turns.insightRouteAgentTurns(systems, window.from(), window.to(), PageRequest.of(0, READ_LIMIT + 1));
        if (candidates.size() != total) return null;
        var traces = candidates.stream().map(row -> (String) row[3])
                .filter(trace -> trace != null && !trace.isBlank()).distinct().toList();
        Map<RouteTrace, Set<String>> agents = new LinkedHashMap<>();
        int spanBudget = READ_LIMIT;
        for (int start = 0; start < traces.size(); start += TRACE_BATCH_SIZE) {
            var batch = spans.insightRouteAgentSpans(systems,
                    traces.subList(start, Math.min(start + TRACE_BATCH_SIZE, traces.size())), PageRequest.of(0, spanBudget + 1));
            if (batch.size() > spanBudget) return null;
            spanBudget -= batch.size();
            for (Object[] span : batch) {
                JsonNode attrs = attributes((String) span[2]);
                if (!"L2".equalsIgnoreCase(attrs.path("agent.layer").asText())) continue;
                String name = attrs.path("agent.name").asText("").strip();
                if (name.isEmpty()) continue;
                agents.computeIfAbsent(new RouteTrace((String) span[0], (String) span[1]), ignored -> new LinkedHashSet<>())
                        .add(name);
            }
        }
        Map<RouteAgent, RouteAgentStats> groups = new LinkedHashMap<>();
        for (Object[] row : candidates) {
            String system = (String) row[0];
            Set<String> names = agents.get(new RouteTrace(system, (String) row[3]));
            String agent = names != null && names.size() == 1 ? names.iterator().next() : null;
            groups.computeIfAbsent(new RouteAgent(system, (String) row[1], agent), ignored -> new RouteAgentStats())
                    .add((Number) row[2]);
        }
        return groups.entrySet().stream().map(entry -> entry.getValue().summarize(entry.getKey())).toList();
    }

    // BUS-002 also includes chitchat. Only use distinguishable terminal outcomes here.
    static Long fallbackAnswers(List<BusinessEvent> turns) {
        record Turn(String system, String producer, String session, String turn) {}
        Map<Turn, String> latest = new LinkedHashMap<>();
        for (BusinessEvent event : turns) {
            if (event.getResult() == null || event.getTurnId() == null || event.getTurnId().isBlank()
                    || event.getSessionId() == null || event.getSessionId().isBlank()) continue;
            String result = event.getResult().strip().toLowerCase(Locale.ROOT);
            switch (result) {
                case "normal", "completed", "fallback", "chitchat", "fallback_or_chitchat" ->
                    latest.put(new Turn(event.getSystemKey(), event.getProducer(), event.getSessionId(), event.getTurnId()), result);
            }
        }
        if (latest.isEmpty() || latest.containsValue("fallback_or_chitchat")) return null;
        return latest.values().stream().filter("fallback"::equals).count();
    }

    private static Map<String, Object> section(Map<String, Object> output, String key) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (output.get(key) instanceof Map<?, ?> existing) {
            existing.forEach((name, value) -> result.put((String) name, value));
        }
        output.put(key, result);
        return result;
    }

    private Map<String, Object> aggregate(List<SpanEntity> spans) {
        Map<Identity, Measurements> groups = new LinkedHashMap<>();
        for (SpanEntity span : spans) {
            JsonNode attrs = attributes(span.getAttributes());
            String name = span.getOperationName();
            if (name == null || name.isBlank() || name.length() > 256) continue;
            String kind = kind(span.getKind(), name, attrs);
            if (kind == null) continue;
            Measurements values = groups.computeIfAbsent(new Identity(span.getSystemKey(), kind, name), ignored -> new Measurements());
            values.calls++;
            String outcome = "RAG".equals(kind) ? attrs.path("rag.outcome").asText("").toLowerCase(Locale.ROOT) : "";
            // Empty retrieval is a completed request. Relevance is a separate measure.
            if ("ERROR".equalsIgnoreCase(span.getStatusCode()) || "error".equals(outcome)) {
                values.failed++;
                String trace = span.getTraceId();
                if (values.failedTraces.size() < FAILED_TRACE_LIMIT && trace != null && trace.matches("[a-f0-9]{32}")) {
                    values.failedTraces.add(trace);
                }
            }
            else if ("OK".equalsIgnoreCase(span.getStatusCode()) || "hit".equals(outcome)
                    || "empty".equals(outcome) || "below_threshold".equals(outcome)) values.succeeded++;
            Long duration = span.getDurationMs();
            if (duration != null && duration >= 0 && span.getClockSkewReason() == null) values.durations.add(duration);
        }
        List<Invocation> calls = groups.entrySet().stream().map(entry -> entry.getValue().summarize(entry.getKey()))
                .sorted(Comparator.comparingLong(Invocation::calls).reversed().thenComparing(Invocation::name))
                .toList();
        List<FailedInvocation> failureTraces = groups.entrySet().stream()
                .filter(entry -> !entry.getValue().failedTraces.isEmpty())
                .map(entry -> new FailedInvocation(entry.getKey().system(), entry.getKey().kind(), entry.getKey().name(),
                        List.copyOf(entry.getValue().failedTraces)))
                .toList();
        return Map.of("calls", calls, "failureTraces", failureTraces);
    }

    private static String kind(String spanKind, String name, JsonNode attrs) {
        if (com.observability.service.AuxModelSummaryService.isAuxModelSpan(attrs)) return null;
        String declared = attrs.path("ai.span.kind").asText("").toUpperCase(Locale.ROOT);
        if (KINDS.contains(declared)) return declared;
        if (!declared.isEmpty()) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.startsWith("mcp:") || attrs.hasNonNull("mcp.tool.name")) return "MCP";
        if (lower.startsWith("skill:") || attrs.hasNonNull("skill.name")) return "SKILL";
        String semantic = attrs.path("gen_ai.span.kind").asText("").toLowerCase(Locale.ROOT);
        if (semantic.isBlank()) semantic = attrs.path("gen_ai.span.type").asText("").toLowerCase(Locale.ROOT);
        if (semantic.isBlank()) semantic = attrs.path("gen_ai.operation.name").asText("").toLowerCase(Locale.ROOT);
        if (semantic.equals("retriever") || lower.startsWith("rag:")
                || attrs.hasNonNull("rag.retriever") || attrs.hasNonNull("rag.doc.count")) return "RAG";
        if (semantic.equals("tool") || semantic.equals("execute_tool") || lower.startsWith("tool:")
                || lower.startsWith("tool.") || attrs.hasNonNull("tool.name")) return "TOOL";
        return spanKind != null && KINDS.contains(spanKind) ? spanKind : null;
    }

    private JsonNode attributes(String raw) {
        if (raw != null) {
            try {
                JsonNode value = mapper.readTree(raw);
                if (value != null && value.isObject()) return value;
            } catch (java.io.IOException invalid) {
                // Older spans without usable attributes can still carry a recognized operation name.
            }
        }
        return mapper.createObjectNode();
    }

    private static long count(Object value) { return value == null ? 0 : ((Number) value).longValue(); }

    private List<ProfileBucket> countDemoReceipts(List<Object[]> candidates) {
        Map<ReceiptAttempt, String> receipts = new LinkedHashMap<>();
        for (Object[] row : candidates) {
            try {
                Map<String, Object> projection = mapper.readValue((String) row[3], new TypeReference<>() {});
                Map<String, Object> business = BusinessResultProjectionValidator.validateEnvelope(projection);
                if (business == null || !"DEMO".equals(business.get("scope"))) continue;
                for (Object item : (List<?>) business.get("operations")) {
                    Map<?, ?> operation = (Map<?, ?>) item;
                    String kind = (String) operation.get("receipt_kind");
                    ReceiptAttempt attempt = new ReceiptAttempt((String) row[0], (String) row[1], (String) row[2],
                            (String) operation.get("operation_id"), (Integer) operation.get("attempt"));
                    receipts.merge(attempt, kind == null ? "" : kind, (first, next) -> first.equals(next) ? first : "");
                }
            } catch (IllegalArgumentException | JsonProcessingException invalid) {
                // Historical invalid projections do not contribute to validated receipt counts.
            }
        }
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String kind : receipts.values()) {
            if (!kind.isEmpty()) counts.merge(kind, 1L, Long::sum);
        }
        return buckets(counts);
    }

    private static IncompleteReplies incompleteReplies(long entered, List<Object[]> rows) {
        Map<String, Long> intents = new LinkedHashMap<>();
        Map<String, Long> statuses = new LinkedHashMap<>();
        Map<String, Long> rounds = new LinkedHashMap<>();
        for (Object[] row : rows) {
            String intent = row[0] instanceof String value && !value.isBlank() ? value : "UNRECORDED";
            long turnCount = count(row[2]);
            intents.merge(intent, 1L, Long::sum);
            statuses.merge(turnCount == 0 ? "NO_TURN" : profileStatus((String) row[1]), 1L, Long::sum);
            rounds.merge(turnCount >= 3 ? "3+" : Long.toString(turnCount), 1L, Long::sum);
        }
        return new IncompleteReplies(entered, rows.size(), buckets(intents), buckets(statuses), buckets(rounds));
    }

    private static String profileStatus(String status) {
        if (status == null) return "UNRECORDED";
        return switch (status) {
            case "waiting", "waiting_user" -> "WAITING_USER";
            case "failed", "error" -> "FAILED";
            case "cancelled" -> "CANCELLED";
            case "active" -> "ACTIVE";
            case "completed" -> "COMPLETED_WITHOUT_REPLY";
            default -> "UNRECORDED";
        };
    }

    private static List<ProfileBucket> buckets(Map<String, Long> counts) {
        return counts.entrySet().stream().map(entry -> new ProfileBucket(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(ProfileBucket::count).reversed().thenComparing(ProfileBucket::key))
                .toList();
    }

    record Cohort(String system, long entered, long withTurn, long withResponse, long completed) {}
    record IncompleteReplies(long entered, long sessions, List<ProfileBucket> intents,
                             List<ProfileBucket> statuses, List<ProfileBucket> rounds) {}
    record ProfileBucket(String key, long count) {}
    private record ReceiptAttempt(String system, String producer, String session, String operation, int attempt) {}
    record PageTraffic(String system, String page, long visits, Long knownVisitors) {}
    record IntentActivity(String system, String intent, long turns, long confidenceSamples, Double averageConfidence) {}
    record AgentIntentActivity(String system, String intent, String agent, long turns, long confidenceSamples,
                               Double averageConfidence) {}
    private record RouteTrace(String system, String traceId) {}
    private record RouteAgent(String system, String intent, String agent) {}

    private static final class RouteAgentStats {
        private long turns;
        private long confidenceSamples;
        private double confidenceTotal;

        private void add(Number sample) {
            turns++;
            if (sample == null) return;
            double value = sample.doubleValue();
            if (value >= 0 && value <= 1) {
                confidenceSamples++;
                confidenceTotal += value;
            }
        }

        private AgentIntentActivity summarize(RouteAgent key) {
            return new AgentIntentActivity(key.system(), key.intent(), key.agent(), turns, confidenceSamples,
                    confidenceSamples == 0 ? null : confidenceTotal / confidenceSamples);
        }
    }
    record SlowSession(String system, String producer, String sessionId, String startedAt, long durationMs, Integer turns) {}
    record SessionLatency(long samples, long p90Ms, List<SlowSession> rows) {}
    record Invocation(String system, String kind, String name, long calls, long succeeded, long failed,
                      long outcomes, Long latencyP95, long latencySamples) {}
    record FailedInvocation(String system, String kind, String name, List<String> traceIds) {}
    private record Identity(String system, String kind, String name) {}

    private static final class Measurements {
        long calls, succeeded, failed;
        final List<Long> durations = new ArrayList<>();
        final Set<String> failedTraces = new LinkedHashSet<>();

        Invocation summarize(Identity key) {
            durations.sort(Long::compareTo);
            Long p95 = durations.isEmpty() ? null : durations.get((int) Math.ceil(durations.size() * 0.95) - 1);
            return new Invocation(key.system(), key.kind(), key.name(), calls, succeeded, failed,
                    succeeded + failed, p95, durations.size());
        }
    }
}
