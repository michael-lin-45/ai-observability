package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricsAgg;
import com.observability.model.SpanEntity;
import com.observability.repository.AgentPerformanceRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.repository.SessionTurnRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 性能查询服务 — 实时从 Span + metrics_agg 聚合。
 *
 * 此前实现读取 agent_performance 静态表，而该表全代码无任何写入方，导致页面永远为空。
 * 现改为实时聚合:
 *  - SpanEntity（每个 LLM 调用产生一条业务 span）: 精确调用次数、真实 operation 耗时分位、
 *    ERROR 状态→错误率，以及 model/agent.name/agent.level 维度。
 *  - metrics_agg（H2）:
 *      llm.first_token.latency → TTFT 样本（修复 publishPercentileHistogram 后到达）
 *      llm.token.per.output.time → TPOT 样本
 *      llm.token.input / llm.token.output → Token 总量（cumulative，取窗口内 MAX）
 */
@Slf4j
@Service
public class AgentPerformanceService {

    // 保留构造参数以兼容 Controller（agent_performance 表已弃用，改为实时聚合）
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);
    private static final int MAX_CACHE_ENTRIES = 64;

    private final AgentPerformanceRepository agentPerformanceRepository;
    private final SpanRepository spanRepository;
    private final MetricsAggRepository metricsAggRepository;
    private final ObjectMapper objectMapper;
    @org.springframework.beans.factory.annotation.Autowired private ScopedAuxiliaryMetrics scopedMetrics;
    @org.springframework.beans.factory.annotation.Autowired private SessionTurnRepository sessionTurns;

    // A duration is not a time range. Never return a different window, even on a cold miss.
    private record WindowKey(Instant from, Instant to, String dimension, List<String> systems) {}
    private final ConcurrentHashMap<WindowKey, CacheEntry> perfCache = new ConcurrentHashMap<>();

    private static final class CacheEntry {
        final CompletableFuture<Map<String, Object>> future = new CompletableFuture<>();
        volatile Instant storedAt;
    }

    /** 主动清缓存（供强制刷新 / 测试调用）。 */
    public void invalidateCache() {
        perfCache.clear();
    }

    public AgentPerformanceService(AgentPerformanceRepository agentPerformanceRepository,
                                   SpanRepository spanRepository,
                                   MetricsAggRepository metricsAggRepository,
                                   ObjectMapper objectMapper) {
        this.agentPerformanceRepository = agentPerformanceRepository;
        this.spanRepository = spanRepository;
        this.metricsAggRepository = metricsAggRepository;
        this.objectMapper = objectMapper;
    }

    // ==================== 对外接口 ====================

    Map<String,Object> getPerformance(Instant from,Instant to,String dimension) { return getPerformanceInternal(from,to,dimension,null); }
    public Map<String,Object> getPerformance(Instant from,Instant to,String dimension,com.observability.security.SystemQueryScope scope) {
        requireScope(scope);
        Instant resolvedTo = to != null ? to : Instant.now();
        Instant resolvedFrom = from != null ? from : resolvedTo.minusSeconds(86400);
        String resolvedDim = (dimension == null || dimension.isBlank()) ? "agent" : dimension;
        return resolveCachedPerformance(resolvedFrom, resolvedTo, resolvedDim, scope);
    }

    private Map<String, Object> resolveCachedPerformance(
            Instant from, Instant to, String dimension, com.observability.security.SystemQueryScope scope) {
        WindowKey key = new WindowKey(from, to, dimension, scope.readableSystemKeys());
        Instant now = Instant.now();

        CacheEntry existing = perfCache.get(key);
        if (existing != null) {
            Map<String, Object> ready = existing.future.getNow(null);
            if (ready != null && existing.storedAt != null
                    && Duration.between(existing.storedAt, now).compareTo(CACHE_TTL) < 0) {
                return ready;
            }
            if (!existing.future.isDone()) {
                return joinEntry(existing);
            }
            perfCache.remove(key, existing);
        }

        CacheEntry entry = new CacheEntry();
        CacheEntry prior = perfCache.putIfAbsent(key, entry);
        if (prior != null) {
            return joinEntry(prior);
        }
        try {
            Map<String, Object> result = getPerformanceInternal(from, to, dimension, scope);
            entry.storedAt = Instant.now();
            entry.future.complete(result);
            evictPerfCacheIfNeeded();
            return result;
        } catch (RuntimeException ex) {
            entry.future.completeExceptionally(ex);
            perfCache.remove(key, entry);
            throw ex;
        }
    }

    private Map<String, Object> joinEntry(CacheEntry entry) {
        try {
            return entry.future.join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(cause);
        }
    }

    private void evictPerfCacheIfNeeded() {
        if (perfCache.size() <= MAX_CACHE_ENTRIES) return;
        perfCache.entrySet().stream()
                .filter(e -> e.getValue().storedAt != null)
                .sorted(Comparator.comparing(e -> e.getValue().storedAt))
                .limit(perfCache.size() - MAX_CACHE_ENTRIES)
                .forEach(e -> perfCache.remove(e.getKey(), e.getValue()));
    }
    private Map<String,Object> getPerformanceInternal(Instant from,Instant to,String dimension,com.observability.security.SystemQueryScope scope) {
        if (to == null) to = Instant.now();
        if (from == null) from = to.minusSeconds(86400);
        if (dimension == null || dimension.isBlank()) dimension = "agent";

        boolean tokenOnly = scope != null && "token".equals(dimension);
        boolean byModel = tokenOnly || "llm".equals(dimension);
        Aggregates agg = computeAggregates(from, to, scope, byModel, tokenOnly);
        Map<String, Agg> groups = byModel ? agg.byModel : agg.byAgent;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dimension", dimension);
        result.put("kpis", buildKpis(groups,scope!=null));
        result.put("tables", Map.of(dimension, buildTableRows(groups, byModel)));
        result.put("boxplots", Map.of(dimension, buildBoxplotEntries(groups)));
        result.put("scatters", Map.of(dimension, buildScatterEntries(groups)));
        result.put("categories", Map.of(dimension, new ArrayList<>(groups.keySet())));
        if(scope!=null) {
            result.put("source_states",agg.sourceStates);
            result.put("system_source_states",agg.systemSourceStates);
            result.put("unavailable_fields",List.of("ttftBoxplot"));
            result.put("ttftWindow","5m"); result.put("boxplots",Map.of());
            if (byModel) result.put("usageByIntent", intentUsageRows(agg));
        }
        return result;
    }

    Map<String,Object> getBoxplotData(Instant from,Instant to,String dimension) { return getBoxplotInternal(from,to,dimension,null); }
    public Map<String,Object> getBoxplotData(Instant from,Instant to,String dimension,com.observability.security.SystemQueryScope scope) {
        requireScope(scope); Map<String,Object> result=getBoxplotInternal(from,to,dimension,scope);
        result.put("ttft",Map.of()); result.put("tpot",Map.of()); result.put("unavailable_fields",List.of("ttft","tpot")); return result;
    }
    private Map<String,Object> getBoxplotInternal(Instant from,Instant to,String dimension,com.observability.security.SystemQueryScope scope) {
        if (to == null) to = Instant.now();
        if (from == null) from = to.minusSeconds(86400);
        if (dimension == null || dimension.isBlank()) dimension = "agent";

        Aggregates agg = computeAggregates(from, to,scope);
        Map<String, Agg> groups = "llm".equals(dimension) ? agg.byModel : agg.byAgent;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dimension", dimension);
        result.put("ttft", buildBoxplotSeries(groups, "ttft"));
        result.put("tpot", buildBoxplotSeries(groups, "tpot"));
        result.put("duration", buildBoxplotSeries(groups, "duration"));
        if(scope!=null) { result.put("source_states",agg.sourceStates); result.put("system_source_states",agg.systemSourceStates); }
        return result;
    }

    Map<String,Object> getScatterData(Instant from,Instant to,String dimension) { return getScatterInternal(from,to,dimension,null); }
    public Map<String,Object> getScatterData(Instant from,Instant to,String dimension,com.observability.security.SystemQueryScope scope) {
        requireScope(scope); return getScatterInternal(from,to,dimension,scope);
    }
    private Map<String,Object> getScatterInternal(Instant from,Instant to,String dimension,com.observability.security.SystemQueryScope scope) {
        if (to == null) to = Instant.now();
        if (from == null) from = to.minusSeconds(86400);
        if (dimension == null || dimension.isBlank()) dimension = "agent";

        Aggregates agg = computeAggregates(from, to,scope);
        Map<String, Agg> groups = "llm".equals(dimension) ? agg.byModel : agg.byAgent;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dimension", dimension);

        List<Map<String, Object>> series = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            Agg g = entry.getValue();
            double avgDuration = g.durations.isEmpty() ? 0.0
                    : g.durations.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("name", entry.getKey());
            List<Map<String, Object>> data = new ArrayList<>();
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("x", scope!=null && g.calls==0?null:g.calls);
            point.put("y", scope!=null && g.durations.isEmpty()?null:Math.round(avgDuration * 100.0) / 100.0);
            data.add(point);
            s.put("data", data);
            series.add(s);
        }
        result.put("series", series);
        if(scope!=null) { result.put("source_states",agg.sourceStates); result.put("system_source_states",agg.systemSourceStates); }
        return result;
    }

    private static void requireScope(com.observability.security.SystemQueryScope scope) {
        if(scope==null || scope.readableSystemKeys().isEmpty()) throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
    }

    // ==================== 聚合核心 ====================

    private Aggregates computeAggregates(Instant from, Instant to, com.observability.security.SystemQueryScope scope) {
        return computeAggregates(from, to, scope, false, false);
    }

    private Aggregates computeAggregates(Instant from, Instant to, com.observability.security.SystemQueryScope scope,
                                          boolean includeIntent, boolean tokenOnly) {
        Aggregates agg = new Aggregates();
        Set<String> callSystems = new HashSet<>();
        Map<List<String>, Set<String>> traceIntents = includeIntent && scope != null && sessionTurns != null
                ? traceIntents(scope.readableSystemKeys(), from, to) : Map.of();

        // ── 1. 从 Span 构建调用次数 / 真实耗时分位 / 错误率（按 model 与 agent 双维度）──
        // 20260828 根治: 只统计 LLM 调用 span（kind=GEN_AI 或 L0/L1/L2:<model> 命名约定）。
        // 原实现遍历全部 span，非模型 span 全部落进 model=unknown（曾达 2.1 万条脏数据），
        // 且模型名被误分进 agent 维度（"Agent TAB 出现 sensenova-6.8-flash-lite" 的来源）。
        try {
            List<SpanEntity> spans = scope==null ? spanRepository.findByStartTimeBetweenOrderByStartTimeDesc(from,to)
                    : spanRepository.findModelAnalyticsSpans(scope.readableSystemKeys(),from,to);
            if (scope != null) spans = AuxModelSummaryService.windowSpans(spans, from, to);
            Map<String, SpanEntity> bySpan = new LinkedHashMap<>();
            for (SpanEntity span : spans) {
                bySpan.put(spanKey(span, span.getSpanId()), span);
            }
            List<SpanEntity> springIntentSpans = new ArrayList<>();
            Set<String> measuredIntentSpans = new HashSet<>();
            for (SpanEntity s : spans) {
                if (scope != null && isAuxiliary(s)) continue;
                if (scope != null && s.getStartTime() != null && !s.getStartTime().isBefore(to)) {
                    continue;
                }
                String operation = firstAttribute(s, "gen_ai.operation.name");
                if (isNonGenerativeOperation(s, operation)) continue;
                if (!isLlmSpan(s, operation)) {
                    if (scope != null && isSpringBusinessModelSpan(s)) springIntentSpans.add(s);
                    continue;
                }
                String model = extractModel(s);
                String measuredModel = model;
                String agent = scopedAgent(s, bySpan);
                String level = extractLevel(s);
                if (model == null) model = "unknown";
                if (scope != null) {
                    callSystems.add(s.getSystemKey());
                    model = s.getSystemKey() + "/" + model;
                    agent = s.getSystemKey() + "/" + Objects.requireNonNullElse(agent, "unknown");
                }

                Agg modelAgg = agg.byModel.computeIfAbsent(model, k -> new Agg());
                modelAgg.calls++;
                StreamingLatency streaming = scope == null ? null : streamingLatency(s);
                addStreamingSample(modelAgg, streaming);
                var tokens = scope == null ? null : usageOf(s);
                addSpanTokens(modelAgg, tokens);
                if (tokens != null && tokens.isReported()) measuredIntentSpans.add(spanKey(s, s.getSpanId()));
                if (includeIntent && scope != null && measuredModel != null) {
                    String intent = firstAttribute(s, "business.intent", "ai.intent", "intent", "intent_id");
                    if (intent == null && s.getTraceId() != null) {
                        Set<String> known = traceIntents.getOrDefault(List.of(s.getSystemKey(), s.getTraceId()), Set.of());
                        if (known.size() == 1) intent = known.iterator().next();
                    }
                    if (intent != null) {
                        Agg usage = agg.byIntent.computeIfAbsent(new IntentKey(s.getSystemKey(), intent, measuredModel), ignored -> new Agg());
                        usage.calls++;
                        addSpanTokens(usage, tokens);
                    }
                }
                boolean isError = "ERROR".equalsIgnoreCase(s.getStatusCode());
                modelAgg.knownOutcomes++;
                if (s.getDurationMs() != null && s.getDurationMs() >= 0 && s.getClockSkewReason() == null) modelAgg.durations.add(s.getDurationMs().doubleValue());
                if (isError) modelAgg.errors++;

                if (agent != null) {
                    Agg agentAgg = agg.byAgent.computeIfAbsent(agent, k -> new Agg());
                    agentAgg.level = level;
                    agentAgg.calls++;
                    addStreamingSample(agentAgg, streaming);
                    addSpanTokens(agentAgg, tokens);
                    agentAgg.knownOutcomes++;
                    if (s.getDurationMs() != null && s.getDurationMs() >= 0 && s.getClockSkewReason() == null) agentAgg.durations.add(s.getDurationMs().doubleValue());
                    if (isError) agentAgg.errors++;
                }
            }
            if (!springIntentSpans.isEmpty()) {
                Set<String> measuredLlmAncestors = new HashSet<>();
                for (String key : measuredIntentSpans) {
                    measuredLlmAncestors.addAll(ancestorSpanKeys(bySpan.get(key), bySpan));
                }
                for (SpanEntity s : springIntentSpans) {
                    String sk = spanKey(s, s.getSpanId());
                    if (measuredLlmAncestors.contains(sk)
                            || !Collections.disjoint(measuredIntentSpans, ancestorSpanKeys(s, bySpan))) continue;
                    callSystems.add(s.getSystemKey());
                    String model = firstAttribute(s, "model.name", "gen_ai.request.model", "gen_ai.response.model");
                    if (model == null || model.isBlank()) continue;
                    String modelKey = scope != null ? s.getSystemKey() + "/" + model : model;
                    Agg modelAgg = agg.byModel.computeIfAbsent(modelKey, k -> new Agg());
                    modelAgg.calls++;
                    modelAgg.knownOutcomes++;
                    if ("ERROR".equalsIgnoreCase(s.getStatusCode())) modelAgg.errors++;
                    if (s.getDurationMs() != null && s.getDurationMs() >= 0 && s.getClockSkewReason() == null) {
                        modelAgg.durations.add(s.getDurationMs().doubleValue());
                    }
                    var tokens = usageOf(s);
                    StreamingLatency streaming = scope == null ? null : streamingLatency(s);
                    addSpanTokens(modelAgg, tokens);
                    addStreamingSample(modelAgg, streaming);
                    String agent = scopedAgent(s, bySpan);
                    if (agent != null) {
                        String agentKey = scope != null ? s.getSystemKey() + "/" + agent : agent;
                        Agg agentAgg = agg.byAgent.computeIfAbsent(agentKey, k -> new Agg());
                        agentAgg.level = extractLevel(s);
                        agentAgg.calls++;
                        agentAgg.knownOutcomes++;
                        if ("ERROR".equalsIgnoreCase(s.getStatusCode())) agentAgg.errors++;
                        if (s.getDurationMs() != null && s.getDurationMs() >= 0 && s.getClockSkewReason() == null) {
                            agentAgg.durations.add(s.getDurationMs().doubleValue());
                        }
                        addSpanTokens(agentAgg, tokens);
                        addStreamingSample(agentAgg, streaming);
                    }
                }
                if (includeIntent && sessionTurns != null) {
                    addSpringIntentUsage(agg, springIntentSpans, bySpan, measuredIntentSpans, scope.readableSystemKeys(), from, to);
                }
            }
        } catch (Exception e) {
            if (scope != null) throw e;
            log.warn("[AgentPerformance] Span aggregation failed: {}", e.getMessage());
        }

        // ── 2. 从 metrics_agg 补充 TTFT / TPOT / Token 总量 ──
        if(scope==null) {
        fillMetricSamples(agg, from, to, "llm.first_token.latency", true, false);
        fillMetricSamples(agg, from, to, "llm.token.per.output.time", false, true);
        fillTokenTotals(agg, from, to, "llm.token.input", true);
        fillTokenTotals(agg, from, to, "llm.token.output", false);
        } else {
            // Token-only requests need metric fallback only for systems without model spans.
            var metricScope = scope;
            if (tokenOnly) {
                var remaining = new java.util.TreeSet<>(scope.readableSystemKeys());
                remaining.removeAll(callSystems);
                metricScope = new com.observability.security.SystemQueryScope(scope.requestedSystemKey(), remaining);
            }
            if (!metricScope.visibleSystemKeys().isEmpty()) for(String id:List.of("RUN-011","RUN-012")) {
            var sourceResult=scopedMetrics.query(id,from,to,"5m",metricScope);agg.sourceStates.put(id,sourceResult.status().name());
            agg.systemSourceStates.put(id,sourceResult.sourceStates());
            for(MetricsAgg row:scopedMetrics.rows(sourceResult)) {
                // A rolling metric bucket cannot identify an individual call. Choose the source
                // once per system, before grouping: a label alias must not create a second bill.
                if (callSystems.contains(row.getSystemKey())) continue;
                // A point at 'from' describes the preceding five minutes, outside the request.
                if (row.getTimestamp() == null || row.getTimestamp().minus(Duration.ofMinutes(5)).isBefore(from)
                        || row.getTimestamp().isAfter(to)) continue;
                String model = extractTagValue(row.getTags(), "model");
                String agent = extractTagValue(row.getTags(), "agent.name");
                if (agent == null || agent.isBlank()) agent = extractTagValue(row.getTags(), "agent_id");
                Agg modelAgg=agg.byModel.computeIfAbsent(row.getSystemKey()+"/"+(model==null?"unknown":model),k -> new Agg());
                addScopedTokens(modelAgg,id,row.getValue().longValue());
                if (agent != null && !agent.isBlank()) {
                    addScopedTokens(agg.byAgent.computeIfAbsent(row.getSystemKey() + "/" + agent, k -> new Agg()),
                            id, row.getValue().longValue());
                }
            }
            }
            if (tokenOnly) {
                agg.byModel.values().forEach(g -> g.scoped=true);
                return agg;
            }
            var ttftResult=scopedMetrics.query("RUN-004",from,to,"5m",scope);agg.sourceStates.put("RUN-004",ttftResult.status().name());
            agg.systemSourceStates.put("RUN-004",ttftResult.sourceStates());
            for(var point:ttftResult.points()) {
                String model=point.tags().getOrDefault("model",point.tags().getOrDefault("gen_ai.request.model","unknown"));
                Agg g=agg.byModel.computeIfAbsent(point.systemKey()+"/"+model,k -> new Agg());
                g.scopedTtftP50=point.p50();g.scopedTtftP95=point.p95();g.scopedTtftP99=point.p99();
                String agent=point.tags().getOrDefault("agent.name",point.tags().get("gen_ai.agent.name"));
                if(agent!=null) {
                    Agg a=agg.byAgent.computeIfAbsent(point.systemKey()+"/"+agent,k -> new Agg());
                    a.scopedTtftP50=point.p50();a.scopedTtftP95=point.p95();a.scopedTtftP99=point.p99();
                }
            }
            agg.byModel.values().forEach(g -> g.scoped=true);agg.byAgent.values().forEach(g -> g.scoped=true);
        }

        return agg;
    }

    /** ObsChatModel's owned INTERNAL span carries the response usage for this model invocation. */
    private boolean isSpringBusinessModelSpan(SpanEntity span) {
        if (!"INTERNAL".equalsIgnoreCase(span.getKind()) || span.getOperationName() == null) return false;
        String model = firstAttribute(span, "model.name");
        return model != null && span.getOperationName().length() > model.length() + "-LLM:".length()
                && span.getOperationName().endsWith("-LLM:" + model);
    }

    private void addSpringIntentUsage(Aggregates aggregates, List<SpanEntity> candidates,
                                      Map<String, SpanEntity> bySpan, Set<String> measuredIntentSpans,
                                      List<String> systems, Instant from, Instant to) {
        Map<List<String>, String> intents = new HashMap<>();
        try {
            // The existing query removes the Trace key when multiple turns share it within a system.
            for (Object[] row : sessionTurns.insightRouteAgentTurns(systems, from, to, Pageable.unpaged())) {
                if (row[3] instanceof String trace && !trace.isBlank())
                    intents.put(List.of((String) row[0], trace), ((String) row[1]).trim());
            }
        } catch (RuntimeException failure) {
            log.warn("[AgentPerformance] Unique turn intent lookup failed", failure);
            return;
        }
        Set<String> ancestorsOfMeasuredSpans = new HashSet<>();
        for (String key : measuredIntentSpans) {
            ancestorsOfMeasuredSpans.addAll(ancestorSpanKeys(bySpan.get(key), bySpan));
        }
        for (SpanEntity span : candidates) {
            String intent = span.getTraceId() == null ? null : intents.get(List.of(span.getSystemKey(), span.getTraceId()));
            if (intent == null || ancestorsOfMeasuredSpans.contains(spanKey(span, span.getSpanId()))
                    || !Collections.disjoint(measuredIntentSpans, ancestorSpanKeys(span, bySpan))) continue;
            var tokens = usageOf(span);
            if (!tokens.isReported()) continue;
            String model = firstAttribute(span, "model.name");
            Agg usage = aggregates.byIntent.computeIfAbsent(new IntentKey(span.getSystemKey(), intent, model), ignored -> new Agg());
            usage.calls++;
            addSpanTokens(usage, tokens);
        }
    }

    private static Set<String> ancestorSpanKeys(SpanEntity span, Map<String, SpanEntity> bySpan) {
        Set<String> ancestors = new HashSet<>();
        for (SpanEntity current = span; current != null && current.getParentSpanId() != null; ) {
            String key = spanKey(current, current.getParentSpanId());
            current = bySpan.get(key);
            if (current == null || !ancestors.add(key)) break;
        }
        return ancestors;
    }

    private Map<List<String>, Set<String>> traceIntents(Collection<String> systems, Instant from, Instant to) {
        Map<List<String>, Set<String>> intents = new LinkedHashMap<>();
        try {
            for (Object[] row : sessionTurns.insightTraceIntents(systems, from, to)) {
                intents.computeIfAbsent(List.of((String) row[0], (String) row[1]), key -> new LinkedHashSet<>())
                        .add(((String) row[2]).trim());
            }
        } catch (RuntimeException failure) {
            log.warn("[AgentPerformance] Same-trace intent lookup failed", failure);
        }
        return intents;
    }

    private static List<IntentUsage> intentUsageRows(Aggregates aggregates) {
        return aggregates.byIntent.entrySet().stream()
                .filter(entry -> entry.getValue().spanInputSamples > 0 || entry.getValue().spanOutputSamples > 0)
                .map(entry -> {
                    IntentKey key = entry.getKey();
                    Agg value = entry.getValue();
                    return new IntentUsage(key.system(), key.intent(), key.model(),
                            observedSpanTokens(value.spanInputSamples, value.spanInputTotal),
                            observedSpanTokens(value.spanOutputSamples, value.spanOutputTotal),
                            value.calls, value.spanInputSamples, value.spanOutputSamples);
                }).toList();
    }

    record IntentUsage(String system, String intent, String model, Long inputTokens, Long outputTokens,
                       long calls, long inputSamples, long outputSamples) {}
    private record IntentKey(String system, String intent, String model) {}

    private boolean isAuxiliary(SpanEntity span) {
        if (span.getAttributes() == null) return false;
        try {
            return AuxModelSummaryService.isAuxModelSpan(objectMapper.readTree(span.getAttributes()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            return false;
        }
    }

    private AuxModelSummaryService.ParsedUsage usageOf(SpanEntity span) {
        Map<String, String> values = new HashMap<>();
        try {
            var attrs = objectMapper.readTree(Objects.toString(span.getAttributes(), "{}"));
            if (attrs != null) attrs.fields().forEachRemaining(field -> {
                if (!field.getValue().isNull() && (field.getKey().startsWith("ai.token.")
                        || field.getKey().startsWith("gen_ai.usage."))) {
                    values.put(field.getKey(), field.getValue().asText());
                }
            });
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            return AuxModelSummaryService.parseGenerationUsage(null);
        }
        return AuxModelSummaryService.parseGenerationUsage(values);
    }

    private static void addSpanTokens(Agg group, AuxModelSummaryService.ParsedUsage usage) {
        if (usage == null || !usage.isReported()) return;
        Long input = usage.inputTokens(), output = usage.outputTokens(), total = usage.totalTokens();
        if (input != null) {
            group.spanInputTotal += input;
            group.spanInputSamples++;
        }
        if (output != null) {
            group.spanOutputTotal += output;
            group.spanOutputSamples++;
        }
        if (total == null && input != null && output != null) total = input + output;
        if (total != null) {
            group.spanTotal += total;
            group.spanTotalSamples++;
        }
    }

    private void addStreamingSample(Agg group, StreamingLatency sample) {
        if (sample == null) return;
        group.streamTtft.add(sample.ttft());
        if (sample.tpot() == null) return;
        group.pairedTtft.add(sample.ttft());
        group.tpot.add(sample.tpot());
    }

    private StreamingLatency streamingLatency(SpanEntity span) {
        if ("ERROR".equalsIgnoreCase(span.getStatusCode()) || span.getClockSkewReason() != null) return null;
        Double output = numericAttribute(span, "gen_ai.usage.output_tokens", "ai.token.output");
        if ("false".equalsIgnoreCase(firstAttribute(span, "streaming", "gen_ai.response.stream"))) return null;
        Double first = numericAttribute(span, "ai.llm.streaming.first_text_ms",
                "gen_ai.client.operation.time_to_first_chunk_ms", "llm.first_token.latency");
        // Legacy streaming instrumentation writes the histogram value in ms
        // on the span without the _ms suffix. Do not infer streaming from a timer alone.
        if (first == null && "true".equalsIgnoreCase(firstAttribute(span, "streaming"))) {
            first = numericAttribute(span, "gen_ai.client.operation.time_to_first_chunk");
            String unit = firstAttribute(span, "gen_ai.client.operation.time_to_first_chunk.unit");
            if (first != null && "s".equals(unit)) first *= 1000;
            else if (unit != null && !"ms".equals(unit)) return null;
        }
        if (first == null || first < 0 || !Double.isFinite(first)) return null;
        Double total = numericAttribute(span, "ai.llm.streaming.total_ms");
        Double dispatch = numericAttribute(span, "bank.model.dispatch.epoch_ns");
        if (first != null && total == null && span.getEndTime() != null
                && "PROVIDER_STREAM_FIRST_EFFECTIVE_OUTPUT_V1".equals(firstAttribute(span, "bank.model.first_output.source"))
                && "TEXT".equals(firstAttribute(span, "bank.model.first_output.kind"))) {
            if (dispatch == null || dispatch <= 0 || span.getStartTime() == null) return null;
            double dispatchMs = dispatch / 1_000_000.0;
            // The provider epoch must agree with the persisted span clock before mixing them.
            if (dispatchMs < span.getStartTime().toEpochMilli()) return null;
            total = span.getEndTime().toEpochMilli() - dispatchMs;
        } else if (first != null && total == null && dispatch == null
                && span.getDurationMs() != null) {
            total = span.getDurationMs().doubleValue();
        }
        if (total != null && total < first) return null;
        if (total == null || total <= first || output == null || output <= 1 || output != Math.rint(output))
            return new StreamingLatency(first, null);
        return new StreamingLatency(first, (total - first) / output);
    }

    private Double numericAttribute(SpanEntity span, String... keys) {
        String source = firstAttribute(span, keys);
        if (source == null) return null;
        try {
            double number = Double.parseDouble(source);
            return Double.isFinite(number) ? number : null;
        } catch (NumberFormatException malformed) {
            return null;
        }
    }

    private record StreamingLatency(double ttft, Double tpot) {}

    private void addScopedTokens(Agg group,String id,long value) {
        group.tokenObserved=true;
        if("RUN-011".equals(id)) {group.tokensIn+=value;group.tokenInObserved=true;}
        else {group.tokensOut+=value;group.tokenOutObserved=true;}
    }

    /** 将 histogram 指标的 avg 样本按 model/agent 收集到对应 Agg 的 ttft/tpot 列表 */
    private void fillMetricSamples(Aggregates agg, Instant from, Instant to,
                                    String metricName, boolean isTtft, boolean isTpot) {
        try {
            List<MetricsAgg> list = metricsAggRepository
                    .findByMetricNameAndTimestampBetweenOrderByTimestampAsc(metricName, from, to);
            for (MetricsAgg m : list) {
                if (m.getValue() == null) continue;
                String model = extractTagValue(m.getTags(), "model");
                String agent = extractTagValue(m.getTags(), "agent.name");
                Agg g = agg.byModel.computeIfAbsent(model != null ? model : "unknown", k -> new Agg());
                if (isTtft) g.ttft.add(m.getValue());
                if (isTpot) g.tpot.add(m.getValue());
                if (agent != null) {
                    Agg ga = agg.byAgent.computeIfAbsent(agent, k -> new Agg());
                    if (isTtft) ga.ttft.add(m.getValue());
                    if (isTpot) ga.tpot.add(m.getValue());
                }
            }
        } catch (Exception e) {
            log.debug("[AgentPerformance] metric sample fill failed for {}: {}", metricName, e.getMessage());
        }
    }

    /** Token 总量（cumulative 计数器，取窗口内 MAX） */
    private void fillTokenTotals(Aggregates agg, Instant from, Instant to,
                                 String metricName, boolean isInput) {
        try {
            List<MetricsAgg> list = metricsAggRepository
                    .findByMetricNameAndTimestampBetweenOrderByTimestampAsc(metricName, from, to);
            for (MetricsAgg m : list) {
                if (m.getValue() == null) continue;
                long v = m.getValue().longValue();
                String model = extractTagValue(m.getTags(), "model");
                String agent = extractTagValue(m.getTags(), "agent.name");
                Agg g = agg.byModel.computeIfAbsent(model != null ? model : "unknown", k -> new Agg());
                if (isInput) g.tokensIn = Math.max(g.tokensIn, v);
                else g.tokensOut = Math.max(g.tokensOut, v);
                if (agent != null) {
                    Agg ga = agg.byAgent.computeIfAbsent(agent, k -> new Agg());
                    if (isInput) ga.tokensIn = Math.max(ga.tokensIn, v);
                    else ga.tokensOut = Math.max(ga.tokensOut, v);
                }
            }
        } catch (Exception e) {
            log.debug("[AgentPerformance] token total fill failed for {}: {}", metricName, e.getMessage());
        }
    }

    // ==================== 结果构建 ====================

    private Map<String, Object> buildKpis(Map<String, Agg> groups,boolean scoped) {
        long totalCalls = 0, totalErrors = 0;
        double totalDuration = 0;
        long totalTokens = 0;
        for (Agg g : groups.values()) {
            totalCalls += g.calls;
            totalErrors += g.errors;
            totalDuration += g.durations.stream().mapToDouble(Double::doubleValue).sum();
            totalTokens += g.tokensIn + g.tokensOut;
        }
        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("totalCalls", totalCalls);
        kpis.put("avgLatency", totalCalls > 0 ? Math.round(totalDuration / totalCalls * 100.0) / 100.0 : 0.0);
        kpis.put("errorRate", totalCalls > 0 ? Math.round(totalErrors * 10000.0 / totalCalls) / 100.0 : 0.0);
        kpis.put("totalTokens", totalTokens);
        if(scoped) {
            kpis.put("totalCalls",totalCalls==0?null:totalCalls);
            if(totalCalls==0 || groups.values().stream().allMatch(g -> g.durations.isEmpty())) kpis.put("avgLatency",null);
            if(totalCalls==0 || groups.values().stream().anyMatch(g -> g.knownOutcomes!=g.calls)) kpis.put("errorRate",null);
            long sumIn = groups.values().stream().mapToLong(g -> g.tokenInObserved ? g.tokensIn : g.spanInputTotal).sum();
            long sumOut = groups.values().stream().mapToLong(g -> g.tokenOutObserved ? g.tokensOut : g.spanOutputTotal).sum();
            boolean anyIn = groups.values().stream().anyMatch(g -> g.tokenInObserved || g.spanInputSamples > 0);
            boolean anyOut = groups.values().stream().anyMatch(g -> g.tokenOutObserved || g.spanOutputSamples > 0);
            kpis.put("inputTokens", anyIn ? sumIn : null);
            kpis.put("outputTokens", anyOut ? sumOut : null);
            long total = 0;
            boolean complete = false;
            for (Agg g : groups.values()) {
                if (g.calls == 0 && !g.tokenObserved) continue;
                if (g.reportedTotal() == null) {
                    complete = false;
                    break;
                }
                total += g.reportedTotal();
                complete = true;
            }
            // Keep the completeness contract. Partial sums use only same-call
            // totals, never an input from one span plus an output from another.
            long recordedCalls = groups.values().stream().mapToLong(g -> g.spanTotalSamples).sum();
            long recordedTokens = groups.values().stream().mapToLong(g -> g.spanTotal).sum();
            kpis.put("reportedTokenCalls", recordedCalls);
            kpis.put("reportedTokens", recordedCalls > 0 ? recordedTokens : null);
            kpis.put("totalTokens", complete ? total : null);
        }
        return kpis;
    }

    private List<Map<String, Object>> buildTableRows(Map<String, Agg> groups, boolean isLlm) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            String key = entry.getKey();
            Agg g = entry.getValue();
            double avgDur = g.avgDuration();
            Map<String, Object> row = new LinkedHashMap<>();
            if (isLlm) {
                row.put("agent", key);
                row.put("model", key);
            } else {
                row.put("agent", key);
                row.put("level", g.level != null ? g.level : "unknown");
            }
            row.put("calls", g.calls);
            row.put("totalLatency", Math.round(avgDur));
            row.put("ttftP50", Math.round(percentile(g.ttft, 0.50)));
            row.put("ttftP95", Math.round(percentile(g.ttft, 0.95)));
            row.put("tpotP50", Math.round(percentile(g.tpot, 0.50)));
            row.put("tpotP95", Math.round(percentile(g.tpot, 0.95)));
            long totalTok = g.tokensIn + g.tokensOut;
            row.put("totalTokens", totalTok);
            row.put("tokenDesc", g.tokensIn + "/" + g.tokensOut);
            row.put("errorRate", g.calls > 0 ? Math.round(g.errors * 10000.0 / g.calls) / 100.0 : 0.0);
            if(g.scoped) {
                if(g.calls==0) row.put("calls",null);
                if(g.durations.isEmpty()) row.put("totalLatency",null);
                row.put("latencyP95", g.durations.isEmpty() ? null : percentile(g.durations, 0.95));
                row.put("latencySampleCount", g.durations.size());
                if(g.calls==0 || g.knownOutcomes!=g.calls) row.put("errorRate",null);
                row.put("ttftP50",g.scopedTtftP50);row.put("ttftP95",g.scopedTtftP95);row.put("ttftP99",g.scopedTtftP99);
                row.put("inputTokens", g.tokenInObserved ? Long.valueOf(g.tokensIn)
                        : observedSpanTokens(g.spanInputSamples, g.spanInputTotal));
                row.put("inputTokenSamples", g.tokenInObserved ? null : g.spanInputSamples);
                row.put("outputTokens", g.tokenOutObserved ? Long.valueOf(g.tokensOut)
                        : observedSpanTokens(g.spanOutputSamples, g.spanOutputTotal));
                row.put("outputTokenSamples", g.tokenOutObserved ? null : g.spanOutputSamples);
                row.put("tpotP50", g.tpot.isEmpty() ? null : percentile(g.tpot, 0.50));
                row.put("tpotP95", g.tpot.isEmpty() ? null : percentile(g.tpot, 0.95));
                row.put("pairedTtftP50", g.pairedTtft.isEmpty() ? null : percentile(g.pairedTtft, 0.50));
                row.put("pairedTtftP95", g.pairedTtft.isEmpty() ? null : percentile(g.pairedTtft, 0.95));
                row.put("pairedTtftP99", g.pairedTtft.isEmpty() ? null : percentile(g.pairedTtft, 0.99));
                row.put("streamTtftSamples", g.streamTtft.size());
                if (!g.streamTtft.isEmpty()) {
                    row.put("streamTtftP50", percentile(g.streamTtft, 0.50));
                    row.put("streamTtftP95", percentile(g.streamTtft, 0.95));
                    row.put("streamTtftP99", percentile(g.streamTtft, 0.99));
                }
                row.put("pairedSamples", g.tpot.size());
                row.put("tokenSource", g.calls > 0 ? "COLLECTED_CALLS" : g.tokenObserved ? "METRIC" : null);
                row.put("totalTokens", g.reportedTotal());
                boolean paired = g.tokenInObserved && g.tokenOutObserved
                        || g.calls > 0 && g.spanInputSamples == g.calls && g.spanOutputSamples == g.calls;
                row.put("tokenDesc", paired ? row.get("inputTokens") + "/" + row.get("outputTokens") : null);
            }
            rows.add(row);
        }
        return rows;
    }

    private static Long observedSpanTokens(long measured, long total) {
        return measured > 0 ? total : null;
    }

    private List<Map<String, Object>> buildBoxplotEntries(Map<String, Agg> groups) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            Map<String, Object> box = computeBoxplot(entry.getValue().ttft);
            Map<String, Object> e = new LinkedHashMap<>(box);
            e.put("name", entry.getKey());
            entries.add(e);
        }
        return entries;
    }

    private List<Map<String, Object>> buildScatterEntries(Map<String, Agg> groups) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            Agg g = entry.getValue();
            double avgDuration = g.avgDuration();
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", entry.getKey());
            List<Map<String, Object>> data = new ArrayList<>();
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("x", g.scoped && g.calls==0?null:g.calls);
            point.put("y", g.scoped && g.durations.isEmpty()?null:Math.round(avgDuration * 100.0) / 100.0);
            data.add(point);
            e.put("data", data);
            entries.add(e);
        }
        return entries;
    }

    private Map<String, Object> buildBoxplotSeries(Map<String, Agg> groups, String field) {
        Map<String, Object> series = new LinkedHashMap<>();
        for (var entry : groups.entrySet()) {
            List<Double> vals;
            if ("tpot".equals(field)) vals = entry.getValue().tpot;
            else if ("duration".equals(field)) vals = entry.getValue().durations;
            else vals = entry.getValue().ttft;
            if(entry.getValue().scoped && vals.isEmpty()) continue;
            series.put(entry.getKey(), computeBoxplot(vals));
        }
        return series;
    }

    // ==================== 维度提取 ====================

    private String extractModel(SpanEntity s) {
        String m = firstAttribute(s, "gen_ai.response.model", "gen_ai.request.model", "model.name", "llm.model");
        if (m == null && s.getOperationName() != null) {
            int i = s.getOperationName().indexOf(':');
            if (i >= 0 && i < s.getOperationName().length() - 1) {
                m = s.getOperationName().substring(i + 1);
            }
        }
        return m;
    }

    private boolean isNonGenerativeOperation(SpanEntity span, String operation) {
        if (operation != null) {
            switch (operation.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "embed", "embedding", "embeddings", "rerank" -> { return true; }
            }
        }
        String kind = firstAttribute(span, "ai.span.kind");
        return "RAG".equalsIgnoreCase(kind) || "TOOL".equalsIgnoreCase(kind);
    }

    /** LLM 调用 span 判定: kind=GEN_AI，或 L0/L1/L2:<model> 命名约定 */
    private boolean isLlmSpan(SpanEntity s, String operation) {
        // Explicit dispatch semantics take precedence over legacy L0/L1/L2 model names.
        if ("invoke_agent".equalsIgnoreCase(operation)) return false;
        if ("GEN_AI".equalsIgnoreCase(s.getKind())) return true;
        String name = s.getOperationName();
        if ("chat".equalsIgnoreCase(operation) || "text_completion".equalsIgnoreCase(operation)) return true;
        return name != null
                && (name.startsWith("L0:") || name.startsWith("L1:") || name.startsWith("L2:"));
    }

    private String extractAgent(SpanEntity s) {
        String a = firstAttribute(s, "agent.name", "gen_ai.agent.name", "ai.agent.name", "agent.id", "agent_id");
        if (a == null && s.getOperationName() != null) {
            int i = s.getOperationName().indexOf(':');
            if (i > 0) a = s.getOperationName().substring(0, i);
        }
        return a;
    }

    private static String spanKey(SpanEntity span, String spanId) {
        return span.getSystemKey() + "/" + span.getTraceId() + "/" + spanId;
    }

    private String scopedAgent(SpanEntity span, Map<String, SpanEntity> bySpan) {
        String own = firstAttribute(span, "agent.name", "gen_ai.agent.name", "ai.agent.name", "agent.id", "agent_id");
        if (own != null) return own;
        SpanEntity parent = span;
        Set<String> visited = new HashSet<>();
        while (parent.getParentSpanId() != null && visited.add(parent.getSpanId())) {
            parent = bySpan.get(spanKey(parent, parent.getParentSpanId()));
            if (parent == null) break;
            String name = firstAttribute(parent, "agent.name", "gen_ai.agent.name", "ai.agent.name", "agent.id", "agent_id");
            if (name != null) return name;
            if ("AGENT".equalsIgnoreCase(parent.getKind()) && parent.getOperationName() != null) {
                return parent.getOperationName();
            }
        }
        return extractAgent(span);
    }

    private String firstAttribute(SpanEntity span, String... keys) {
        for (String key : keys) {
            String value = extractFromAttrs(span.getAttributes(), key);
            if (value != null && !value.isBlank()) return value;
        }
        return null;
    }

    private String extractLevel(SpanEntity s) {
        String l = extractFromAttrs(s.getAttributes(), "agent.level");
        if (l == null) {
            String a = extractAgent(s);
            if (a != null && (a.startsWith("L0") || a.startsWith("L1") || a.startsWith("L2"))) l = a;
        }
        return l;
    }

    private String extractFromAttrs(String attrsJson, String key) {
        if (attrsJson == null || attrsJson.isBlank()) return null;
        // Avoid reparsing a large attribute blob for absent optional tags. Escaped keys need Jackson.
        if (!attrsJson.contains(key) && !attrsJson.contains("\\u")) return null;
        try {
            var value = objectMapper.readTree(attrsJson).get(key);
            return value == null || !value.isValueNode() || value.isNull() ? null : value.asText();
        } catch (Exception e) {
            return null;
        }
    }

    private String extractTagValue(String tagsJson, String key) {
        return extractFromAttrs(tagsJson, key);
    }

    // ==================== 统计工具 ====================

    private double percentile(List<Double> values, double p) {
        if (values == null || values.isEmpty()) return 0.0;
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int idx = (int) Math.ceil(p * sorted.size()) - 1;
        if (idx < 0) idx = 0;
        if (idx >= sorted.size()) idx = sorted.size() - 1;
        return sorted.get(idx);
    }

    private Map<String, Object> computeBoxplot(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return Map.of("min", 0.0, "q1", 0.0, "median", 0.0, "q3", 0.0, "max", 0.0);
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        return Map.of(
                "min", sorted.get(0),
                "q1", percentile(sorted, 0.25),
                "median", percentile(sorted, 0.50),
                "q3", percentile(sorted, 0.75),
                "max", sorted.get(n - 1)
        );
    }

    // ==================== 内部数据结构 ====================

    private static class Agg {
        long calls = 0;
        long errors = 0;
        String level;
        List<Double> durations = new ArrayList<>();
        List<Double> ttft = new ArrayList<>();
        List<Double> tpot = new ArrayList<>();
        List<Double> streamTtft = new ArrayList<>();
        List<Double> pairedTtft = new ArrayList<>();
        long tokensIn = 0;
        long tokensOut = 0;
        long spanInputTotal, spanInputSamples, spanOutputTotal, spanOutputSamples;
        long spanTotal, spanTotalSamples;
        Long reportedTotal() {
            if (calls > 0) return spanTotalSamples == calls ? spanTotal : null;
            // Native-only counters keep their published subtotal, including single-sided series.
            return tokenObserved ? tokensIn + tokensOut : null;
        }
        boolean scoped,tokenObserved,tokenInObserved,tokenOutObserved;
        long knownOutcomes;
        Double scopedTtftP50,scopedTtftP95,scopedTtftP99;

        double avgDuration() {
            return durations.isEmpty() ? 0.0
                    : durations.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        }
    }

    private static class Aggregates {
        Map<String,String> sourceStates=new LinkedHashMap<>();
        Map<String,Map<String,com.observability.metrics.MetricDataStatus>> systemSourceStates=new LinkedHashMap<>();
        Map<String, Agg> byModel = new LinkedHashMap<>();
        Map<IntentKey, Agg> byIntent = new LinkedHashMap<>();
        Map<String, Agg> byAgent = new LinkedHashMap<>();
    }
}
