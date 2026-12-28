package com.observability.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.AuxModelCallVO;
import com.observability.dto.AuxModelSummaryVO;
import com.observability.dto.AuxModelSummaryVO.GapNote;
import com.observability.dto.AuxModelSummaryVO.GroupSummary;
import com.observability.dto.AuxModelSummaryVO.OverallSummary;
import com.observability.dto.AuxModelSummaryVO.UsageCoverage;
import com.observability.ingest.ProcessAttributeReadPolicy;
import com.observability.model.SpanEntity;
import com.observability.repository.SpanRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Platform-generic auxiliary model observability parser and aggregator.
 *
 * <p>Recognizes the internal {@code ai.aux.*} namespace ({@code EMBEDDING}, {@code RERANK},
 * {@code RECOMMENDATION}) strictly before any generic {@code GEN_AI} inference so auxiliary
 * calls never pollute generation LLM accounting, token totals, or TTFT.</p>
 *
 * <p>Contains zero domain/system-specific hardcoding.</p>
 */
@Slf4j
@Service
public class AuxModelSummaryService {

    public static final String DATA_SCOPE_COLLECTED_CALLS = "COLLECTED_CALLS";
    public static final String KIND_GENERATION = "GENERATION";
    public static final String KIND_EMBEDDING = "EMBEDDING";
    public static final String KIND_RERANK = "RERANK";
    public static final String KIND_RECOMMENDATION = "RECOMMENDATION";
    public static final String KIND_ALL = "ALL";

    public static final Set<String> AUX_KINDS = Set.of(KIND_EMBEDDING, KIND_RERANK, KIND_RECOMMENDATION);
    public static final List<String> ALL_MODEL_KINDS = List.of(
            KIND_GENERATION, KIND_EMBEDDING, KIND_RERANK, KIND_RECOMMENDATION);

    public static final String USAGE_MEASURED = "MEASURED";
    public static final String USAGE_PARTIAL = "PARTIAL";
    public static final String USAGE_UNREPORTED = "UNREPORTED";
    public static final String USAGE_INVALID = "INVALID";

    public static final String TERMINAL_DEF_STANDARD = "TECHNICAL_ERROR_OR_SPAN_ERROR";
    public static final String PERCENTILE_METHOD = "NEAREST_RANK_RAW_SAMPLES";
    public static final String TOKEN_NOTE = "SEPARATED_BY_MODEL_KIND_NO_HYBRID_TOTAL";

    private static final Set<String> TECHNICAL_FAILURE_OUTCOMES = Set.of(
            "ERROR", "TIMEOUT", "INVALID_RESPONSE", "FAILED", "TECHNICAL_ERROR");

    private static final Set<String> ALLOWED_AUX_ATTR_KEYS = Set.of(
            "ai.aux.kind", "ai.aux.operation", "ai.aux.model", "ai.aux.version",
            "ai.aux.outcome", "ai.aux.attempt_count", "ai.aux.item_count",
            "ai.aux.candidate_count", "ai.aux.result_count", "ai.aux.usage_state",
            "ai.aux.input_tokens", "ai.aux.output_tokens", "ai.aux.total_tokens",
            "ai.aux.unit", "ai.span.kind", "ai.aux.logical_call_id",
            "graph.id", "graph.run.id", "graph.node.id", "graph.node.execution_id",
            "http.request.method", "http.response.status_code",
            "error.type", "error.http_status",
            "session_id", "session.id", "openjiuwen.session_id", "sessionId",
            "obs.producer", "obs.system_key"
    );

    private static final int MAX_RETURNED_CALLS = 500;
    private static final int MAX_SCANNED_SPANS = 50_000;

    private final SpanRepository spanRepository;
    private final ObjectMapper objectMapper;

    public AuxModelSummaryService(SpanRepository spanRepository, ObjectMapper objectMapper) {
        this.spanRepository = spanRepository;
        this.objectMapper = objectMapper;
    }

    // ==================== Strict Auxiliary Classification ====================

    /**
     * Resolves an auxiliary model kind ({@code EMBEDDING | RERANK | RECOMMENDATION})
     * from {@code ai.aux.kind} first, or explicit {@code ai.span.kind}.
     *
     * <p>Returns {@code null} for legacy spans or non-auxiliary kinds so existing
     * {@code TraceQueryService} classification stays 100% unchanged.</p>
     */
    public static String resolveAuxKind(Map<String, String> attrs) {
        if (attrs == null || attrs.isEmpty()) {
            return null;
        }
        String auxDeclared = normalizeAuxToken(attrs.get("ai.aux.kind"));
        if (auxDeclared != null) {
            return auxDeclared;
        }
        String spanDeclared = normalizeAuxToken(attrs.get("ai.span.kind"));
        if (spanDeclared != null) {
            return spanDeclared;
        }
        return normalizeAuxToken(attrs.get("span.kind"));
    }

    /** JSON-node variant for {@code InsightActivity} without re-parsing into maps. */
    public static boolean isAuxModelSpan(JsonNode attrs) {
        if (attrs == null || !attrs.isObject()) {
            return false;
        }
        if (normalizeAuxToken(textNode(attrs, "ai.aux.kind")) != null) {
            return true;
        }
        if (normalizeAuxToken(textNode(attrs, "ai.span.kind")) != null) {
            return true;
        }
        return normalizeAuxToken(textNode(attrs, "span.kind")) != null;
    }

    public static boolean isAuxModelSpan(Map<String, String> attrs) {
        return resolveAuxKind(attrs) != null;
    }

    private static String normalizeAuxToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return AUX_KINDS.contains(upper) ? upper : null;
    }

    private static String textNode(JsonNode node, String key) {
        JsonNode child = node.get(key);
        return (child != null && child.isValueNode() && !child.isNull()) ? child.asText("") : null;
    }

    /**
     * Privacy-safe attribute projection for auxiliary model spans on Trace detail trees.
     * Drops any prompt, response, user profile, location coordinate, candidate ID list,
     * vector payload, product text, header, or auth attribute that may have been emitted.
     */
    public static Map<String, String> filterSafeAuxAttributes(Map<String, String> attrs) {
        if (attrs == null || attrs.isEmpty()) {
            return Map.of();
        }
        Map<String, String> safe = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : attrs.entrySet()) {
            String key = entry.getKey();
            if (key == null) continue;
            if (ALLOWED_AUX_ATTR_KEYS.contains(key)) {
                safe.put(key, entry.getValue());
            }
        }
        return safe;
    }

    // ==================== Strict Usage Validation (A04) ====================

    public record ParsedUsage(
            String usageState,
            Long inputTokens,
            Long outputTokens,
            Long totalTokens,
            String unit,
            String reason
    ) {
        public boolean isReported() {
            return USAGE_MEASURED.equals(usageState) || USAGE_PARTIAL.equals(usageState);
        }
    }

    private sealed interface StrictLong permits AbsentLong, InvalidLong, ValidLong {}
    private record AbsentLong() implements StrictLong {}
    private record InvalidLong(String reason) implements StrictLong {}
    private record ValidLong(long value) implements StrictLong {}

    private static final StrictLong ABSENT = new AbsentLong();

    private static StrictLong parseStrictLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return ABSENT;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("-")) {
            if (trimmed.substring(1).matches("[0-9]+")) {
                return new InvalidLong("NEGATIVE_VALUE");
            }
            return new InvalidLong("NON_NUMERIC_VALUE");
        }
        if (!trimmed.matches("[0-9]+")) {
            return new InvalidLong("NON_NUMERIC_VALUE");
        }
        try {
            return new ValidLong(Long.parseLong(trimmed));
        } catch (NumberFormatException overflow) {
            return new InvalidLong("NUMERIC_OVERFLOW");
        }
    }

    /**
     * Parses auxiliary model usage strictly from {@code ai.aux.*} usage fields.
     * Never falls back to vector dimensions, item counts, candidate counts, or
     * {@code max_completion_tokens}. Never coerces missing/invalid values to {@code 0}.
     */
    public static ParsedUsage parseAuxUsage(String auxKind, Map<String, String> attrs) {
        if (attrs == null) {
            return new ParsedUsage(USAGE_UNREPORTED, null, null, null, null, "NO_REPORTED_FIELDS");
        }
        String declaredState = upperTrimOrNull(attrs.get("ai.aux.usage_state"));
        String unit = trimOrNull(attrs.get("ai.aux.unit"));
        return validateUsageTriplet(
                auxKind,
                declaredState,
                parseStrictLong(attrs.get("ai.aux.input_tokens")),
                parseStrictLong(attrs.get("ai.aux.output_tokens")),
                parseStrictLong(attrs.get("ai.aux.total_tokens")),
                unit,
                true
        );
    }

    /**
     * Parses generation ({@code GEN_AI}) token usage strictly for collected-call comparison.
     * Prefers {@code ai.token.*} / {@code gen_ai.usage.input_tokens|output_tokens} and falls
     * back to legacy prompt/completion aliases without double-counting dual writes.
     */
    public static ParsedUsage parseGenerationUsage(Map<String, String> attrs) {
        if (attrs == null) {
            return new ParsedUsage(USAGE_UNREPORTED, null, null, null, "tokens", "NO_REPORTED_FIELDS");
        }
        StrictLong inVal = firstStrictLong(attrs, "ai.token.input", "gen_ai.usage.input_tokens",
                "gen_ai.usage.prompt_tokens");
        StrictLong outVal = firstStrictLong(attrs, "ai.token.output", "gen_ai.usage.output_tokens",
                "gen_ai.usage.completion_tokens");
        StrictLong totalVal = firstStrictLong(attrs, "gen_ai.usage.total_tokens", "ai.token.total");
        return validateUsageTriplet(KIND_GENERATION, null, inVal, outVal, totalVal, "tokens", false);
    }

    private static StrictLong firstStrictLong(Map<String, String> attrs, String... keys) {
        for (String key : keys) {
            if (attrs.containsKey(key) && attrs.get(key) != null && !attrs.get(key).isBlank()) {
                return parseStrictLong(attrs.get(key));
            }
        }
        return ABSENT;
    }

    private static ParsedUsage validateUsageTriplet(String kind,
                                                    String declaredState,
                                                    StrictLong inRaw,
                                                    StrictLong outRaw,
                                                    StrictLong totalRaw,
                                                    String unit,
                                                    boolean inputOnlyCanBeMeasured) {
        if (USAGE_INVALID.equals(declaredState)) {
            return new ParsedUsage(USAGE_INVALID, null, null, null, unit, "DECLARED_INVALID");
        }
        if (inRaw instanceof InvalidLong inv) {
            return new ParsedUsage(USAGE_INVALID, null, null, null, unit, inv.reason());
        }
        if (outRaw instanceof InvalidLong inv) {
            return new ParsedUsage(USAGE_INVALID, null, null, null, unit, inv.reason());
        }
        if (totalRaw instanceof InvalidLong inv) {
            return new ParsedUsage(USAGE_INVALID, null, null, null, unit, inv.reason());
        }

        Long in = inRaw instanceof ValidLong v ? v.value() : null;
        Long out = outRaw instanceof ValidLong v ? v.value() : null;
        Long total = totalRaw instanceof ValidLong v ? v.value() : null;

        if (in == null && out == null && total == null) {
            String reason = USAGE_UNREPORTED.equals(declaredState) ? "DECLARED_UNREPORTED" : "NO_REPORTED_FIELDS";
            return new ParsedUsage(USAGE_UNREPORTED, null, null, null, unit, reason);
        }

        // All three present: verify exact consistency (never sum input + output + total).
        if (in != null && out != null && total != null) {
            try {
                long sum = Math.addExact(in, out);
                if (sum != total) {
                    return new ParsedUsage(USAGE_INVALID, null, null, null, unit, "TOTAL_MISMATCH");
                }
            } catch (ArithmeticException overflow) {
                return new ParsedUsage(USAGE_INVALID, null, null, null, unit, "NUMERIC_OVERFLOW");
            }
            String state = USAGE_PARTIAL.equals(declaredState) ? USAGE_PARTIAL : USAGE_MEASURED;
            return new ParsedUsage(state, in, out, total, unit, "CONSISTENT_ALL");
        }

        // Total only: preserve total without guessing input/output split.
        if (in == null && out == null) {
            String state = USAGE_PARTIAL.equals(declaredState) ? USAGE_PARTIAL : USAGE_MEASURED;
            return new ParsedUsage(state, null, null, total, unit, "TOTAL_ONLY");
        }

        // Input + output without total: keep provable input/output without inventing total on the call VO.
        if (in != null && out != null) {
            String state = USAGE_PARTIAL.equals(declaredState) ? USAGE_PARTIAL : USAGE_MEASURED;
            return new ParsedUsage(state, in, out, null, unit, "INPUT_OUTPUT_ONLY");
        }

        // Single side + total: validate part <= total, keep only provable fields.
        if (total != null) {
            long part = in != null ? in : out;
            if (part > total) {
                return new ParsedUsage(USAGE_INVALID, null, null, null, unit, "TOTAL_MISMATCH");
            }
            return new ParsedUsage(USAGE_PARTIAL, in, out, total, unit, "PARTIAL_WITH_TOTAL");
        }

        // Input only or output only.
        if (in != null) {
            boolean measured = USAGE_MEASURED.equals(declaredState)
                    || (inputOnlyCanBeMeasured && KIND_EMBEDDING.equals(kind) && !USAGE_PARTIAL.equals(declaredState));
            return new ParsedUsage(measured ? USAGE_MEASURED : USAGE_PARTIAL, in, null, null, unit, "INPUT_ONLY");
        }
        return new ParsedUsage(USAGE_MEASURED.equals(declaredState) ? USAGE_MEASURED : USAGE_PARTIAL,
                null, out, null, unit, "OUTPUT_ONLY");
    }

    // ==================== Deduplication (A03) ====================

    private record SpanIdentityKey(String systemKey, String traceId, String spanId) {}

    /** Repository BETWEEN includes the right endpoint. Adjacent call windows must not overlap. */
    static List<SpanEntity> inWindow(List<SpanEntity> spans, Instant from, Instant to) {
        if (spans == null) return List.of();
        return spans.stream().filter(Objects::nonNull).filter(s -> s.getStartTime() == null
                || (!s.getStartTime().isBefore(from) && s.getStartTime().isBefore(to))).toList();
    }

    static List<SpanEntity> windowSpans(List<SpanEntity> spans, Instant from, Instant to) {
        return deduplicateByIdentity(inWindow(spans, from, to)).spans();
    }

    public record DeduplicatedSpans(List<SpanEntity> spans, int replayedCount) {}

    /**
     * Deduplicates exported span replays by {@code (systemKey, traceId, spanId)}.
     * Preserves the first observed copy in order; if a later copy has richer status/attributes
     * while the first was empty, keeps deterministic selection without double-counting.
     */
    public static DeduplicatedSpans deduplicateByIdentity(List<SpanEntity> spans) {
        if (spans == null || spans.isEmpty()) {
            return new DeduplicatedSpans(List.of(), 0);
        }
        Map<SpanIdentityKey, SpanEntity> unique = new LinkedHashMap<>();
        int replayed = 0;
        for (SpanEntity span : spans) {
            if (span == null) continue;
            if (span.getSpanId() == null || span.getSpanId().isBlank()) {
                // Keep unkeyable legacy test entities without colliding them.
                unique.put(new SpanIdentityKey(span.getSystemKey(), span.getTraceId(),
                        "__anon__" + System.identityHashCode(span)), span);
                continue;
            }
            SpanIdentityKey key = new SpanIdentityKey(
                    span.getSystemKey() == null ? "" : span.getSystemKey(),
                    span.getTraceId() == null ? "" : span.getTraceId(),
                    span.getSpanId());
            if (unique.containsKey(key)) {
                replayed++;
                continue;
            }
            unique.put(key, span);
        }
        return new DeduplicatedSpans(new ArrayList<>(unique.values()), replayed);
    }

    // ==================== Trace-Level Projection ====================

    public record TraceAuxProjection(List<AuxModelCallVO> auxCalls, AuxModelSummaryVO summary) {}

    /**
     * Builds the trace-level auxiliary model call list and summary from raw spans.
     *
     * <p>When the trace contains zero auxiliary model spans, returns an empty call list
     * and {@code null} summary to keep legacy trace responses 100% unchanged.</p>
     */
    public TraceAuxProjection summarizeTrace(List<SpanEntity> rawSpans) {
        if (rawSpans == null || rawSpans.isEmpty()) {
            return new TraceAuxProjection(List.of(), null);
        }
        DeduplicatedSpans dedup = deduplicateByIdentity(rawSpans);
        List<SpanEntity> spans = dedup.spans();
        Map<String, SpanEntity> spanById = new HashMap<>();
        Map<String, Map<String, String>> attrsBySpanId = new HashMap<>();
        Map<String, List<SpanEntity>> childrenByParent = new HashMap<>();

        for (SpanEntity span : spans) {
            Map<String, String> attrs = parseAttributes(span.getAttributes());
            if (span.getSpanId() != null) {
                spanById.put(span.getSpanId(), span);
                attrsBySpanId.put(span.getSpanId(), attrs);
            }
            if (span.getParentSpanId() != null && !span.getParentSpanId().isBlank()) {
                childrenByParent.computeIfAbsent(span.getParentSpanId(), k -> new ArrayList<>()).add(span);
            }
        }

        List<AuxModelCallVO> auxCalls = new ArrayList<>();
        List<AuxModelCallVO> allModelCalls = new ArrayList<>();
        Set<String> systems = new TreeSet<>();
        Instant minTime = null;
        Instant maxTime = null;

        for (SpanEntity span : spans) {
            if (span.getSystemKey() != null && !span.getSystemKey().isBlank()) {
                systems.add(span.getSystemKey());
            }
            Map<String, String> attrs = span.getSpanId() != null
                    ? attrsBySpanId.getOrDefault(span.getSpanId(), Map.of())
                    : parseAttributes(span.getAttributes());
            attrs = summaryAttributes(span.getOperationName(), attrs,
                    span.getSpanId() == null ? List.of() : childrenByParent.getOrDefault(span.getSpanId(), List.of()), attrsBySpanId);
            String spanKind = TraceQueryService.classifySpanKind(span.getOperationName(), attrs);
            if (AUX_KINDS.contains(spanKind)) {
                AuxModelCallVO call = buildAuxCall(span, spanKind, attrs, spanById, attrsBySpanId, childrenByParent);
                auxCalls.add(call);
                allModelCalls.add(call);
                minTime = minInstant(minTime, span.getStartTime());
                maxTime = maxInstant(maxTime, span.getEndTime() != null ? span.getEndTime() : span.getStartTime());
            } else if ("GEN_AI".equals(spanKind)) {
                AuxModelCallVO call = buildGenerationCall(span, attrs, spanById, attrsBySpanId, childrenByParent);
                allModelCalls.add(call);
                minTime = minInstant(minTime, span.getStartTime());
                maxTime = maxInstant(maxTime, span.getEndTime() != null ? span.getEndTime() : span.getStartTime());
            }
        }

        if (auxCalls.isEmpty()) {
            return new TraceAuxProjection(List.of(), null);
        }

        AuxModelSummaryVO summary = buildSummary(
                KIND_ALL,
                new ArrayList<>(systems),
                minTime,
                maxTime,
                allModelCalls,
                auxCalls,
                dedup.replayedCount(),
                false
        );
        return new TraceAuxProjection(auxCalls, summary);
    }

    // ==================== Window Query API (GET /api/v1/ai/model-calls/summary) ====================

    /**
     * Queries persisted spans within {@code [from, to)} for the authorized {@code readableSystems}
     * and returns a collected-calls summary separated strictly by model kind.
     */
    public AuxModelSummaryVO queryModelCallsSummary(List<String> readableSystems,
                                                    Instant from,
                                                    Instant to,
                                                    String modelKindFilter) {
        String normalizedFilter = normalizeModelKindFilter(modelKindFilter);
        Instant effectiveTo = to == null ? Instant.now() : to;
        Instant effectiveFrom = from == null ? effectiveTo.minusSeconds(24L * 3600L) : from;
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new IllegalArgumentException("from must not be after to");
        }
        if (readableSystems == null || readableSystems.isEmpty()) {
            return buildSummary(normalizedFilter, List.of(), effectiveFrom, effectiveTo,
                    List.of(), List.of(), 0, false);
        }

        List<SpanEntity> rawSpans = spanRepository.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(
                readableSystems, effectiveFrom, effectiveTo);
        boolean truncated = false;
        rawSpans = inWindow(rawSpans, effectiveFrom, effectiveTo);
        if (rawSpans.size() > MAX_SCANNED_SPANS) {
            rawSpans = rawSpans.subList(0, MAX_SCANNED_SPANS);
            truncated = true;
        }

        DeduplicatedSpans dedup = deduplicateByIdentity(rawSpans);
        List<SpanEntity> spans = dedup.spans();

        // Group lookups by (systemKey, traceId) to avoid cross-trace spanId collisions.
        Map<String, Map<String, SpanEntity>> spanByTraceAndId = new HashMap<>();
        Map<String, Map<String, Map<String, String>>> attrsByTraceAndId = new HashMap<>();
        Map<String, Map<String, List<SpanEntity>>> childrenByTraceAndParent = new HashMap<>();

        for (SpanEntity span : spans) {
            String traceKey = traceScopeKey(span.getSystemKey(), span.getTraceId());
            Map<String, String> attrs = parseAttributes(span.getAttributes());
            if (span.getSpanId() != null) {
                spanByTraceAndId.computeIfAbsent(traceKey, k -> new HashMap<>()).put(span.getSpanId(), span);
                attrsByTraceAndId.computeIfAbsent(traceKey, k -> new HashMap<>()).put(span.getSpanId(), attrs);
            }
            if (span.getParentSpanId() != null && !span.getParentSpanId().isBlank()) {
                childrenByTraceAndParent.computeIfAbsent(traceKey, k -> new HashMap<>())
                        .computeIfAbsent(span.getParentSpanId(), k -> new ArrayList<>())
                        .add(span);
            }
        }

        List<AuxModelCallVO> allCalls = new ArrayList<>();
        for (SpanEntity span : spans) {
            String traceKey = traceScopeKey(span.getSystemKey(), span.getTraceId());
            Map<String, SpanEntity> spanById = spanByTraceAndId.getOrDefault(traceKey, Map.of());
            Map<String, Map<String, String>> attrsById = attrsByTraceAndId.getOrDefault(traceKey, Map.of());
            Map<String, List<SpanEntity>> childrenByParent = childrenByTraceAndParent.getOrDefault(traceKey, Map.of());
            Map<String, String> attrs = span.getSpanId() != null
                    ? attrsById.getOrDefault(span.getSpanId(), Map.of())
                    : parseAttributes(span.getAttributes());

            attrs = summaryAttributes(span.getOperationName(), attrs,
                    span.getSpanId() == null ? List.of() : childrenByParent.getOrDefault(span.getSpanId(), List.of()), attrsById);
            String kind = TraceQueryService.classifySpanKind(span.getOperationName(), attrs);
            if (AUX_KINDS.contains(kind)) {
                allCalls.add(buildAuxCall(span, kind, attrs, spanById, attrsById, childrenByParent));
            } else if ("GEN_AI".equals(kind)) {
                allCalls.add(buildGenerationCall(span, attrs, spanById, attrsById, childrenByParent));
            }
        }

        List<AuxModelCallVO> selectedCalls = KIND_ALL.equals(normalizedFilter)
                ? allCalls
                : allCalls.stream().filter(c -> normalizedFilter.equals(c.kind())).toList();

        List<AuxModelCallVO> returnedCalls = selectedCalls.size() > MAX_RETURNED_CALLS
                ? selectedCalls.subList(0, MAX_RETURNED_CALLS)
                : selectedCalls;
        if (selectedCalls.size() > MAX_RETURNED_CALLS) {
            truncated = true;
        }

        return buildSummary(
                normalizedFilter,
                readableSystems,
                effectiveFrom,
                effectiveTo,
                selectedCalls,
                returnedCalls,
                dedup.replayedCount(),
                truncated
        );
    }

    public static String normalizeModelKindFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return KIND_ALL;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (KIND_ALL.equals(upper) || KIND_GENERATION.equals(upper) || AUX_KINDS.contains(upper)) {
            return upper;
        }
        throw new IllegalArgumentException("Unsupported modelKind: " + raw);
    }

    // ==================== Call Extraction ====================

    // A legacy RAG stage can identify a rerank request. Keep its original
    // Trace classification and never treat retrieval duration as embedding time.
    static Map<String, String> summaryAttributes(String operation, Map<String, String> attrs,
            List<SpanEntity> children, Map<String, Map<String, String>> byId) {
        if (!"RAG:rerank".equalsIgnoreCase(operation) || resolveAuxKind(attrs) != null) return attrs;
        String model = trimOrNull(attrs.get("rag.reranker"));
        Integer candidates = parseNonNegativeInt(attrs.get("rag.candidate_count"));
        if (model == null || !model.matches("[a-zA-Z0-9._:/-]{1,128}") || candidates == null || candidates == 0) return attrs;
        for (SpanEntity child : children) {
            if (child.getSpanId() != null && KIND_RERANK.equals(resolveAuxKind(byId.get(child.getSpanId())))) return attrs;
        }
        Map<String, String> projected = new LinkedHashMap<>(attrs);
        projected.put("ai.aux.kind", KIND_RERANK);
        projected.put("ai.aux.model", model);
        projected.put("ai.aux.candidate_count", candidates.toString());
        Integer returned = parseNonNegativeInt(attrs.get("rag.rerank.count"));
        if (returned != null) projected.put("ai.aux.result_count", returned.toString());
        return projected;
    }

    private AuxModelCallVO buildAuxCall(SpanEntity span,
                                        String kind,
                                        Map<String, String> attrs,
                                        Map<String, SpanEntity> spanById,
                                        Map<String, Map<String, String>> attrsBySpanId,
                                        Map<String, List<SpanEntity>> childrenByParent) {
        ParsedUsage usage = parseAuxUsage(kind, attrs);
        List<SpanEntity> directChildren = span.getSpanId() == null
                ? List.of()
                : childrenByParent.getOrDefault(span.getSpanId(), List.of());

        int childHttpAttempts = 0;
        int failedHttpAttempts = 0;
        String childHttpErrorCode = null;
        for (SpanEntity child : directChildren) {
            Map<String, String> childAttrs = child.getSpanId() != null
                    ? attrsBySpanId.getOrDefault(child.getSpanId(), Map.of())
                    : parseAttributes(child.getAttributes());
            if (isHttpClientAttempt(child, childAttrs)) {
                childHttpAttempts++;
                if (isSpanError(child.getStatusCode())) {
                    failedHttpAttempts++;
                    if (childHttpErrorCode == null) {
                        childHttpErrorCode = safeErrorCode(childAttrs);
                    }
                }
            }
        }

        int attemptCount = parseAttemptCount(attrs.get("ai.aux.attempt_count"), childHttpAttempts);
        int retryCount = Math.max(0, attemptCount - 1);

        String statusCode = normalizeStatusCode(span.getStatusCode());
        String rawOutcome = upperTrimOrNull(attrs.get("ai.aux.outcome"));
        String outcome = rawOutcome != null ? rawOutcome
                : ("ERROR".equals(statusCode) ? "ERROR" : ("OK".equals(statusCode) ? "SUCCESS" : "UNKNOWN"));

        boolean degradedEmpty = "DEGRADED_EMPTY".equals(outcome) && !"ERROR".equals(statusCode);
        boolean failed = "ERROR".equals(statusCode) || TECHNICAL_FAILURE_OUTCOMES.contains(outcome);

        String errorCode = null;
        if (failed) {
            errorCode = safeErrorCode(attrs);
            if (errorCode == null) {
                errorCode = childHttpErrorCode;
            }
        }

        String operation = firstNonBlank(trimOrNull(attrs.get("ai.aux.operation")), trimOrNull(span.getOperationName()));
        String model = trimOrNull(attrs.get("ai.aux.model"));
        String version = trimOrNull(attrs.get("ai.aux.version"));

        return new AuxModelCallVO(
                span.getTraceId(),
                span.getSpanId(),
                span.getParentSpanId(),
                findNodeAncestorSpanId(span, spanById, attrsBySpanId),
                span.getSystemKey(),
                kind,
                operation,
                model,
                version,
                span.getStartTime(),
                validDurationMs(span),
                outcome,
                statusCode,
                failed,
                degradedEmpty,
                attemptCount,
                retryCount,
                childHttpAttempts,
                failedHttpAttempts,
                parseNonNegativeInt(attrs.get("ai.aux.item_count")),
                parseNonNegativeInt(attrs.get("ai.aux.candidate_count")),
                parseNonNegativeInt(attrs.get("ai.aux.result_count")),
                usage.usageState(),
                usage.inputTokens(),
                usage.outputTokens(),
                usage.totalTokens(),
                usage.unit(),
                usage.reason(),
                errorCode
        );
    }

    private AuxModelCallVO buildGenerationCall(SpanEntity span,
                                               Map<String, String> attrs,
                                               Map<String, SpanEntity> spanById,
                                               Map<String, Map<String, String>> attrsBySpanId,
                                               Map<String, List<SpanEntity>> childrenByParent) {
        ParsedUsage usage = parseGenerationUsage(attrs);
        List<SpanEntity> directChildren = span.getSpanId() == null
                ? List.of()
                : childrenByParent.getOrDefault(span.getSpanId(), List.of());

        int childHttpAttempts = 0;
        int failedHttpAttempts = 0;
        String childHttpErrorCode = null;
        for (SpanEntity child : directChildren) {
            Map<String, String> childAttrs = child.getSpanId() != null
                    ? attrsBySpanId.getOrDefault(child.getSpanId(), Map.of())
                    : parseAttributes(child.getAttributes());
            if (isHttpClientAttempt(child, childAttrs)) {
                childHttpAttempts++;
                if (isSpanError(child.getStatusCode())) {
                    failedHttpAttempts++;
                    if (childHttpErrorCode == null) {
                        childHttpErrorCode = safeErrorCode(childAttrs);
                    }
                }
            }
        }

        int attemptCount = Math.max(1, childHttpAttempts);
        int retryCount = Math.max(0, attemptCount - 1);
        String statusCode = normalizeStatusCode(span.getStatusCode());
        boolean failed = "ERROR".equals(statusCode);
        String outcome = failed ? "ERROR" : ("OK".equals(statusCode) ? "SUCCESS" : "UNKNOWN");
        String model = firstNonBlank(
                trimOrNull(attrs.get("gen_ai.response.model")),
                trimOrNull(attrs.get("gen_ai.request.model")),
                trimOrNull(attrs.get("model.name")));
        String errorCode = failed ? firstNonBlank(safeErrorCode(attrs), childHttpErrorCode) : null;

        return new AuxModelCallVO(
                span.getTraceId(),
                span.getSpanId(),
                span.getParentSpanId(),
                findNodeAncestorSpanId(span, spanById, attrsBySpanId),
                span.getSystemKey(),
                KIND_GENERATION,
                trimOrNull(span.getOperationName()),
                model,
                trimOrNull(attrs.get("gen_ai.response.version")),
                span.getStartTime(),
                validDurationMs(span),
                outcome,
                statusCode,
                failed,
                false,
                attemptCount,
                retryCount,
                childHttpAttempts,
                failedHttpAttempts,
                null,
                null,
                null,
                usage.usageState(),
                usage.inputTokens(),
                usage.outputTokens(),
                usage.totalTokens(),
                usage.unit(),
                usage.reason(),
                errorCode
        );
    }

    // ==================== Aggregation (A01, A03, A04, A07, A08) ====================

    private AuxModelSummaryVO buildSummary(String modelKind,
                                           List<String> appliedSystems,
                                           Instant from,
                                           Instant to,
                                           List<AuxModelCallVO> callsForAggregation,
                                           List<AuxModelCallVO> returnedCalls,
                                           int deduplicatedReplayCount,
                                           boolean truncated) {
        Map<String, List<AuxModelCallVO>> byKind = new LinkedHashMap<>();
        List<String> kindsToEmit = KIND_ALL.equals(modelKind) ? ALL_MODEL_KINDS : List.of(modelKind);
        for (String kind : kindsToEmit) {
            byKind.put(kind, new ArrayList<>());
        }
        for (AuxModelCallVO call : callsForAggregation) {
            byKind.computeIfAbsent(call.kind(), k -> new ArrayList<>()).add(call);
        }

        Map<String, GroupSummary> groups = new LinkedHashMap<>();
        for (Map.Entry<String, List<AuxModelCallVO>> entry : byKind.entrySet()) {
            groups.put(entry.getKey(), summarizeGroup(entry.getKey(), entry.getValue()));
        }

        OverallSummary overall = summarizeOverall(callsForAggregation, groups.values());
        List<GapNote> gaps = buildGaps(groups, overall);

        return new AuxModelSummaryVO(
                DATA_SCOPE_COLLECTED_CALLS,
                modelKind,
                appliedSystems,
                from == null ? null : from.toString(),
                to == null ? null : to.toString(),
                groups,
                overall,
                gaps,
                deduplicatedReplayCount,
                truncated,
                returnedCalls
        );
    }

    private GroupSummary summarizeGroup(String kind, List<AuxModelCallVO> calls) {
        int logicalCalls = calls.size();
        int physicalAttempts = 0;
        int retryCount = 0;
        int failedCalls = 0;
        int degradedEmptyCount = 0;
        List<Long> durations = new ArrayList<>();

        int measuredCount = 0;
        int partialCount = 0;
        int unreportedCount = 0;
        int invalidCount = 0;

        long inputSum = 0;
        boolean hasInput = false;
        long outputSum = 0;
        boolean hasOutput = false;
        long reportedTotalSum = 0;
        boolean hasReportedTotal = false;
        boolean allReportedHaveTotal = true;
        Set<String> units = new LinkedHashSet<>();

        for (AuxModelCallVO call : calls) {
            physicalAttempts += Math.max(1, call.attemptCount());
            retryCount += Math.max(0, call.retryCount());
            if (call.failed()) failedCalls++;
            if (call.degradedEmpty()) degradedEmptyCount++;
            if (call.durationMs() != null && call.durationMs() >= 0) {
                durations.add(call.durationMs());
            }
            if (call.unit() != null && !call.unit().isBlank()) {
                units.add(call.unit());
            }

            switch (call.usageState()) {
                case USAGE_MEASURED -> measuredCount++;
                case USAGE_PARTIAL -> partialCount++;
                case USAGE_INVALID -> invalidCount++;
                default -> unreportedCount++;
            }

            if (USAGE_MEASURED.equals(call.usageState()) || USAGE_PARTIAL.equals(call.usageState())) {
                if (call.inputTokens() != null) {
                    inputSum += call.inputTokens();
                    hasInput = true;
                }
                if (call.outputTokens() != null) {
                    outputSum += call.outputTokens();
                    hasOutput = true;
                }
                // Count total ONCE per call: prefer explicit totalTokens; otherwise derive from in+out ONLY when both exist.
                if (call.totalTokens() != null) {
                    reportedTotalSum += call.totalTokens();
                    hasReportedTotal = true;
                } else if (call.inputTokens() != null && call.outputTokens() != null) {
                    reportedTotalSum += (call.inputTokens() + call.outputTokens());
                    hasReportedTotal = true;
                } else {
                    allReportedHaveTotal = false;
                }
            }
        }

        int reportedCount = measuredCount + partialCount;
        UsageCoverage coverage = new UsageCoverage(
                reportedCount,
                logicalCalls,
                logicalCalls == 0 ? null : ((double) reportedCount) / logicalCalls,
                reportedCount + "/" + logicalCalls,
                measuredCount,
                partialCount,
                unreportedCount,
                invalidCount
        );

        Long totalTokens;
        Long partialReportedTotal = null;
        String totalTokensStatus;
        if (logicalCalls == 0 || reportedCount == 0) {
            totalTokens = null;
            totalTokensStatus = invalidCount > 0 ? "INVALID" : "UNREPORTED";
        } else if (KIND_GENERATION.equals(kind) && (unreportedCount > 0 || invalidCount > 0 || !allReportedHaveTotal)) {
            // A07: if any generation call lacks valid complete usage, the group total remains missing/incomplete.
            totalTokens = null;
            partialReportedTotal = hasReportedTotal ? reportedTotalSum : null;
            totalTokensStatus = "INCOMPLETE";
        } else if (!hasReportedTotal) {
            totalTokens = null;
            totalTokensStatus = hasInput && !hasOutput ? "INPUT_ONLY" : (hasOutput && !hasInput ? "OUTPUT_ONLY" : "UNREPORTED");
        } else if (unreportedCount == 0 && invalidCount == 0 && allReportedHaveTotal) {
            totalTokens = reportedTotalSum;
            totalTokensStatus = "COMPLETE";
        } else {
            // Auxiliary group with mix of reported total and unreported/invalid/input-only calls.
            totalTokens = null;
            partialReportedTotal = reportedTotalSum;
            totalTokensStatus = "INCOMPLETE";
        }

        durations.sort(Long::compareTo);
        Double failureRate = logicalCalls == 0 ? null : ((double) failedCalls) / logicalCalls;
        String unit = units.size() == 1 ? units.iterator().next() : (units.isEmpty() ? null : "MIXED");

        return new GroupSummary(
                kind,
                logicalCalls,
                physicalAttempts,
                retryCount,
                failedCalls,
                degradedEmptyCount,
                TERMINAL_DEF_STANDARD,
                failureRate,
                durations.size(),
                nearestRankPercentile(durations, 0.50),
                nearestRankPercentile(durations, 0.95),
                PERCENTILE_METHOD,
                coverage,
                hasInput ? inputSum : null,
                hasOutput ? outputSum : null,
                totalTokens,
                partialReportedTotal,
                totalTokensStatus,
                unit
        );
    }

    private OverallSummary summarizeOverall(List<AuxModelCallVO> calls, Collection<GroupSummary> groups) {
        int logicalCalls = calls.size();
        int physicalAttempts = 0;
        int retryCount = 0;
        int failedCalls = 0;
        int degradedEmptyCount = 0;
        int measuredCount = 0;
        int partialCount = 0;
        int unreportedCount = 0;
        int invalidCount = 0;
        List<Long> rawDurations = new ArrayList<>();

        for (AuxModelCallVO call : calls) {
            physicalAttempts += Math.max(1, call.attemptCount());
            retryCount += Math.max(0, call.retryCount());
            if (call.failed()) failedCalls++;
            if (call.degradedEmpty()) degradedEmptyCount++;
            if (call.durationMs() != null && call.durationMs() >= 0) {
                rawDurations.add(call.durationMs());
            }
            switch (call.usageState()) {
                case USAGE_MEASURED -> measuredCount++;
                case USAGE_PARTIAL -> partialCount++;
                case USAGE_INVALID -> invalidCount++;
                default -> unreportedCount++;
            }
        }

        Set<String> nonEmptyTerminalDefs = new LinkedHashSet<>();
        for (GroupSummary group : groups) {
            if (group.logicalCalls() > 0 && group.terminalDefinition() != null) {
                nonEmptyTerminalDefs.add(group.terminalDefinition());
            }
        }
        boolean failureRateComparable = nonEmptyTerminalDefs.size() <= 1;
        Double failureRate = (logicalCalls == 0 || !failureRateComparable)
                ? null
                : ((double) failedCalls) / logicalCalls;

        // A08: recompute P50/P95 strictly from the combined raw sample durations.
        rawDurations.sort(Long::compareTo);
        int reportedCount = measuredCount + partialCount;
        UsageCoverage coverage = new UsageCoverage(
                reportedCount,
                logicalCalls,
                logicalCalls == 0 ? null : ((double) reportedCount) / logicalCalls,
                reportedCount + "/" + logicalCalls,
                measuredCount,
                partialCount,
                unreportedCount,
                invalidCount
        );

        return new OverallSummary(
                logicalCalls,
                physicalAttempts,
                retryCount,
                failedCalls,
                degradedEmptyCount,
                failureRateComparable && nonEmptyTerminalDefs.size() == 1
                        ? nonEmptyTerminalDefs.iterator().next()
                        : "INCOMPARABLE",
                failureRateComparable,
                failureRate,
                rawDurations.size(),
                nearestRankPercentile(rawDurations, 0.50),
                nearestRankPercentile(rawDurations, 0.95),
                PERCENTILE_METHOD,
                coverage,
                null,
                TOKEN_NOTE
        );
    }

    private List<GapNote> buildGaps(Map<String, GroupSummary> groups, OverallSummary overall) {
        List<GapNote> gaps = new ArrayList<>();
        if (overall.usageCoverage().unreportedCount() > 0) {
            gaps.add(new GapNote(
                    "UNREPORTED_USAGE",
                    KIND_ALL,
                    overall.usageCoverage().unreportedCount(),
                    "Some collected model calls did not report usage; values are kept unreported and never coerced to 0."));
        }
        if (overall.usageCoverage().invalidCount() > 0) {
            gaps.add(new GapNote(
                    "INVALID_USAGE",
                    KIND_ALL,
                    overall.usageCoverage().invalidCount(),
                    "Some collected model calls reported invalid or conflicting usage and were excluded from token totals."));
        }
        GroupSummary gen = groups.get(KIND_GENERATION);
        if (gen != null && "INCOMPLETE".equals(gen.totalTokensStatus())) {
            gaps.add(new GapNote(
                    "TOKEN_TOTAL_INCOMPLETE",
                    KIND_GENERATION,
                    gen.usageCoverage().unreportedCount() + gen.usageCoverage().invalidCount(),
                    "Generation token total is incomplete because at least one generation call lacks valid usage; auxiliary usage does not fill it."));
        }
        // A08: collected call logs carry no offline relevance labels.
        gaps.add(new GapNote(
                "QUALITY_LABELS_MISSING",
                KIND_ALL,
                null,
                "Offline relevance labels are absent in collected call telemetry; accuracy/nDCG/Recall cannot be inferred from call counts or latency."));
        return gaps;
    }

    static Long nearestRankPercentile(List<Long> sortedValues, double percentile) {
        if (sortedValues == null || sortedValues.isEmpty()) {
            return null;
        }
        int index = (int) Math.ceil(sortedValues.size() * percentile) - 1;
        index = Math.max(0, Math.min(index, sortedValues.size() - 1));
        return sortedValues.get(index);
    }

    // ==================== Utilities ====================

    private static boolean isHttpClientAttempt(SpanEntity child, Map<String, String> childAttrs) {
        if (child == null) return false;
        String kind = child.getKind();
        if ("CLIENT".equalsIgnoreCase(kind) || "HTTP".equalsIgnoreCase(kind)) {
            if (childAttrs.containsKey("http.request.method")
                    || childAttrs.containsKey("http.response.status_code")
                    || childAttrs.containsKey("url.full")
                    || childAttrs.containsKey("url.path")) {
                return true;
            }
            String op = child.getOperationName();
            return op != null && (op.toUpperCase(Locale.ROOT).startsWith("HTTP ")
                    || op.toUpperCase(Locale.ROOT).startsWith("POST ")
                    || op.toUpperCase(Locale.ROOT).startsWith("GET "));
        }
        return childAttrs.containsKey("http.response.status_code")
                && childAttrs.containsKey("http.request.method");
    }

    private static String findNodeAncestorSpanId(SpanEntity span,
                                                 Map<String, SpanEntity> spanById,
                                                 Map<String, Map<String, String>> attrsBySpanId) {
        String parentId = span.getParentSpanId();
        Set<String> visited = new HashSet<>();
        if (span.getSpanId() != null) visited.add(span.getSpanId());
        while (parentId != null && !parentId.isBlank() && visited.add(parentId)) {
            SpanEntity parent = spanById.get(parentId);
            if (parent == null) break;
            Map<String, String> parentAttrs = attrsBySpanId.getOrDefault(parentId, Map.of());
            String kind = TraceQueryService.classifySpanKind(parent.getOperationName(), parentAttrs);
            if ("GRAPH_NODE".equals(kind) || parentAttrs.containsKey("graph.node.id")) {
                return parent.getSpanId();
            }
            parentId = parent.getParentSpanId();
        }
        return null;
    }

    private static Long validDurationMs(SpanEntity span) {
        if (span == null) return null;
        if (span.getClockSkewReason() != null && !span.getClockSkewReason().isBlank()) {
            return null;
        }
        if (span.getDurationMs() != null) {
            return span.getDurationMs() >= 0 ? span.getDurationMs() : null;
        }
        if (span.getStartTime() != null && span.getEndTime() != null) {
            long ms = span.getEndTime().toEpochMilli() - span.getStartTime().toEpochMilli();
            return ms >= 0 ? ms : null;
        }
        return null;
    }

    private static int parseAttemptCount(String raw, int childHttpAttempts) {
        Integer parsed = parseNonNegativeInt(raw);
        if (parsed != null && parsed >= 1) {
            return parsed;
        }
        return Math.max(1, childHttpAttempts);
    }

    private static Integer parseNonNegativeInt(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (!trimmed.matches("[0-9]+")) return null;
        try {
            return Integer.valueOf(trimmed);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String safeErrorCode(Map<String, String> attrs) {
        if (attrs == null || attrs.isEmpty()) return null;
        String httpStatus = trimOrNull(attrs.get("error.http_status"));
        if (httpStatus != null && httpStatus.matches("[0-9]{3}")) return httpStatus;
        String respStatus = trimOrNull(attrs.get("http.response.status_code"));
        if (respStatus != null && respStatus.matches("[0-9]{3}")) return respStatus;
        String errorType = trimOrNull(attrs.get("error.type"));
        if (errorType != null && errorType.matches("[A-Za-z0-9_.:-]{1,64}")) return errorType;
        return null;
    }

    private static boolean isSpanError(String statusCode) {
        return statusCode != null && "ERROR".equalsIgnoreCase(statusCode.trim());
    }

    private static String normalizeStatusCode(String statusCode) {
        if (statusCode == null || statusCode.isBlank()) return "UNSET";
        return statusCode.trim().toUpperCase(Locale.ROOT);
    }

    private static String traceScopeKey(String systemKey, String traceId) {
        return (systemKey == null ? "" : systemKey) + "\0" + (traceId == null ? "" : traceId);
    }

    private Map<String, String> parseAttributes(String attributesJson) {
        if (attributesJson == null || attributesJson.isBlank()) return Map.of();
        String projected = ProcessAttributeReadPolicy.project(attributesJson, objectMapper);
        if (projected == null || projected.isBlank() || "{}".equals(projected)) return Map.of();
        try {
            Map<String, Object> decoded = objectMapper.readValue(
                    projected, new TypeReference<Map<String, Object>>() {});
            Map<String, String> raw = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : decoded.entrySet()) {
                Object value = entry.getValue();
                raw.put(entry.getKey(), value == null ? null
                        : value instanceof String text ? text
                        : objectMapper.writeValueAsString(value));
            }
            return raw;
        } catch (Exception e) {
            log.debug("[AuxModelSummary] Failed to parse attributes: {}", e.getMessage());
            return Map.of();
        }
    }

    private static Instant minInstant(Instant a, Instant b) {
        if (b == null) return a;
        if (a == null) return b;
        return b.isBefore(a) ? b : a;
    }

    private static Instant maxInstant(Instant a, Instant b) {
        if (b == null) return a;
        if (a == null) return b;
        return b.isAfter(a) ? b : a;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static String trimOrNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String upperTrimOrNull(String value) {
        String trimmed = trimOrNull(value);
        return trimmed == null ? null : trimmed.toUpperCase(Locale.ROOT);
    }
}
